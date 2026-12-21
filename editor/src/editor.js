// The code editor shown inside the app. Kotlin calls window.PP; changes go back through window.Host.
import { EditorState, Compartment } from "@codemirror/state";
import { EditorView, keymap, lineNumbers, highlightActiveLine, highlightActiveLineGutter, highlightSpecialChars, drawSelection } from "@codemirror/view";
import { defaultKeymap, history, historyKeymap, indentWithTab, undo, redo, indentMore } from "@codemirror/commands";
import { search, searchKeymap, openSearchPanel, highlightSelectionMatches } from "@codemirror/search";
import { closeBrackets, closeBracketsKeymap, autocompletion, completionKeymap } from "@codemirror/autocomplete";
import { bracketMatching, indentOnInput, indentUnit, syntaxHighlighting, defaultHighlightStyle, StreamLanguage } from "@codemirror/language";
import { oneDarkHighlightStyle } from "@codemirror/theme-one-dark";
import { languageFor, detectIndent } from "./languages.js";

const docs = new Map(); // path -> { state }
const themeSlot = new Compartment();
let current = null, view = null, look = { dark: true, size: 14 };

export function themeSpec(cfg = look) {
  const dark = Boolean(cfg.dark);
  const accent = dark ? "#5fe0a8" : "#0b6b49";
  const bg = dark ? "#0e1512" : "#f7faf8";
  const fg = dark ? "#e6ede9" : "#17201b";
  const muted = dark ? "#b4c3bb" : "#46544d";
  const panelBg = dark ? "#1f2a25" : "#e3ebe7";
  const border = dark ? "#33413a" : "#c6d2cb";
  const inputBg = dark ? "#141d19" : "#f7faf8";
  const inputBorder = dark ? "#6f8078" : "#6f7f77";
  const btnBg = dark ? "#27332d" : "#dce5e0";
  const btnFg = dark ? "#d3e9dd" : "#0a1f16";
  const btnActiveBg = dark ? "#1d4434" : "#c3f0da";
  const btnActiveFg = dark ? "#c4f5dd" : "#002114";

  return {
    "&": { height: "100%", fontSize: cfg.size + "px", backgroundColor: bg, color: fg },
    ".cm-scroller": { fontFamily: "monospace", lineHeight: "1.5" },
    ".cm-gutters": { backgroundColor: "transparent", border: "none", color: dark ? "#6f8078" : "#6f7f77" },
    ".cm-activeLine, .cm-activeLineGutter": { backgroundColor: dark ? "#ffffff0a" : "#0000000a" },
    ".cm-cursor": { borderLeftColor: accent, borderLeftWidth: "2px" },
    "&.cm-focused .cm-selectionBackground, .cm-selectionBackground": { backgroundColor: dark ? "#2b5a45" : "#bfe8d3" },
    ".cm-searchMatch": { backgroundColor: dark ? "#5fe0a838" : "#0b6b4929", borderRadius: "2px" },
    ".cm-searchMatch.cm-searchMatch-selected": { backgroundColor: dark ? "#5fe0a880" : "#0b6b4966", outline: `1px solid ${accent}` },
    ".cm-panels": { backgroundColor: panelBg, color: fg, borderColor: border },
    ".cm-panels.cm-panels-top": { borderBottom: `1px solid ${border}` },
    ".cm-panel.cm-search": {
      display: "flex",
      flexWrap: "wrap",
      alignItems: "center",
      gap: "6px",
      padding: "8px 46px 8px 10px",
      position: "relative",
      fontFamily: "system-ui, -apple-system, sans-serif",
      fontSize: "13px",
    },
    ".cm-panel.cm-search br": { display: "none" },
    ".cm-panel.cm-search input, .cm-panel.cm-search button, .cm-panel.cm-search label": { margin: "0" },
    ".cm-panel .cm-textfield": {
      flex: "1 1 132px",
      minWidth: "120px",
      minHeight: "36px",
      boxSizing: "border-box",
      padding: "6px 10px",
      fontSize: "14px",
      color: fg,
      backgroundColor: inputBg,
      border: `1px solid ${inputBorder}`,
      borderRadius: "8px",
      outline: "none",
    },
    ".cm-panel .cm-textfield::placeholder": { color: muted, opacity: "1" },
    ".cm-panel .cm-textfield:focus": {
      borderColor: accent,
      boxShadow: `0 0 0 1px ${accent}`,
      outline: "none",
    },
    ".cm-panel .cm-button": {
      minHeight: "36px",
      boxSizing: "border-box",
      padding: "0 12px",
      fontSize: "13px",
      fontWeight: "500",
      color: btnFg,
      backgroundImage: "none",
      backgroundColor: btnBg,
      border: `1px solid ${border}`,
      borderRadius: "8px",
      outline: "none",
      cursor: "pointer",
    },
    ".cm-panel .cm-button:active": {
      backgroundImage: "none",
      backgroundColor: btnActiveBg,
      color: btnActiveFg,
    },
    ".cm-panel .cm-button:focus-visible": {
      borderColor: accent,
      boxShadow: `0 0 0 1px ${accent}`,
      outline: "none",
    },
    ".cm-panel.cm-search label": {
      display: "inline-flex",
      alignItems: "center",
      gap: "6px",
      minHeight: "32px",
      padding: "0 4px",
      fontSize: "13px",
      color: muted,
      whiteSpace: "nowrap",
      cursor: "pointer",
      userSelect: "none",
    },
    ".cm-panel.cm-search input[type=\"checkbox\"]": {
      width: "18px",
      height: "18px",
      minHeight: "18px",
      margin: "0",
      accentColor: accent,
      cursor: "pointer",
      outline: "none",
    },
    ".cm-panel.cm-search button[name=\"close\"]": {
      position: "absolute",
      top: "6px",
      right: "6px",
      width: "36px",
      height: "36px",
      minHeight: "36px",
      padding: "0",
      margin: "0",
      display: "inline-flex",
      alignItems: "center",
      justifyContent: "center",
      fontSize: "20px",
      lineHeight: "1",
      color: fg,
      backgroundColor: "transparent",
      border: "none",
      borderRadius: "18px",
      outline: "none",
      cursor: "pointer",
    },
    ".cm-panel.cm-search button[name=\"close\"]:active": {
      backgroundColor: btnBg,
    },
    ".cm-panel.cm-search button[name=\"close\"]:focus-visible": {
      boxShadow: `0 0 0 2px ${accent}`,
    },
  };
}

export const buildTheme = (cfg = look) => [
  EditorView.theme(themeSpec(cfg), { dark: Boolean(cfg.dark) }),
  syntaxHighlighting(cfg.dark ? oneDarkHighlightStyle : defaultHighlightStyle, { fallback: true }),
];

let timer = 0;
function report() {
  clearTimeout(timer); timer = 0;
  const d = docs.get(current);
  if (d && view && typeof window !== "undefined" && window.Host) {
    d.state = view.state;
    window.Host.changed(current, view.state.doc.toString());
  }
}

export const makeState = (path, text, cfg = look) => EditorState.create({
  doc: text,
  extensions: [
    lineNumbers(), highlightActiveLine(), highlightActiveLineGutter(), highlightSpecialChars(), drawSelection(), history(), indentOnInput(), bracketMatching(),
    closeBrackets(), autocompletion({ activateOnTyping: false }), highlightSelectionMatches(), search({ top: true }),
    indentUnit.of(detectIndent(path, text)), themeSlot.of(buildTheme(cfg)), languageFor(path, StreamLanguage),
    // Phone keyboards would otherwise "correct" code.
    EditorView.contentAttributes.of({ autocapitalize: "off", autocorrect: "off", spellcheck: "false", "aria-label": "Code editor" }),
    keymap.of([...closeBracketsKeymap, ...defaultKeymap, ...searchKeymap, ...historyKeymap, ...completionKeymap, indentWithTab]),
    EditorView.updateListener.of((u) => { if (u.docChanged && !timer) timer = setTimeout(report, 200); }),
  ],
});

export function lineAnchor(state, line) {
  if (!(line > 0)) return null;
  return state.doc.line(Math.min(line, state.doc.lines)).from;
}

if (typeof window !== "undefined") {
  window.PP = {
    look(dark, size) { look = { dark, size }; document.body.style.background = dark ? "#0e1512" : "#f7faf8"; if (view) view.dispatch({ effects: themeSlot.reconfigure(buildTheme(look)) }); },
    /** Shows a file. Its undo history is kept while the editor stays open, unless the text differs from what the app has. */
    open(path, text, line) {
      if (timer) report();
      if (docs.get(current)) docs.get(current).state = view.state;
      let d = docs.get(path);
      if (!d || d.state.doc.toString() !== text.replace(/\r\n?/g, "\n")) { d = { state: makeState(path, text, look) }; docs.set(path, d); }
      current = path;
      if (!view) view = new EditorView({ state: d.state, parent: document.body }); else view.setState(d.state);
      view.dispatch({ effects: themeSlot.reconfigure(buildTheme(look)) });
      const anchor = lineAnchor(view.state, line);
      if (anchor !== null) view.dispatch({ selection: { anchor }, effects: EditorView.scrollIntoView(anchor, { y: "center" }) });
    },
    close(path) { docs.delete(path); if (current === path) current = null; },
    flush() { if (timer) report(); return true; },
    /** The current text, for saving. */
    text() { return view.state.doc.toString(); },
    insert(t) { view.dispatch(view.state.replaceSelection(t), { scrollIntoView: true }); view.focus(); },
    tab() { indentMoreOrInsert(); view.focus(); },
    undo() { undo(view); view.focus(); },
    redo() { redo(view); view.focus(); },
    find() { openSearchPanel(view); },
  };
}

function indentMoreOrInsert() {
  if (view.state.selection.main.empty) view.dispatch(view.state.replaceSelection(view.state.facet(indentUnit)), { scrollIntoView: true }); else indentMore(view);
}
