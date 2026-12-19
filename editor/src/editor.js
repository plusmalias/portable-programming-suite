// The code editor shown inside the app. Kotlin calls window.PP; changes go back through window.Host.
import { EditorState, Compartment } from "@codemirror/state";
import { EditorView, keymap, lineNumbers, highlightActiveLine, highlightActiveLineGutter, highlightSpecialChars, drawSelection } from "@codemirror/view";
import { defaultKeymap, history, historyKeymap, indentWithTab, undo, redo, indentMore } from "@codemirror/commands";
import { search, searchKeymap, openSearchPanel, highlightSelectionMatches } from "@codemirror/search";
import { closeBrackets, closeBracketsKeymap, autocompletion, completionKeymap } from "@codemirror/autocomplete";
import { bracketMatching, indentOnInput, indentUnit, syntaxHighlighting, defaultHighlightStyle, StreamLanguage } from "@codemirror/language";
import { oneDarkHighlightStyle } from "@codemirror/theme-one-dark";
import { languageFor, detectIndent } from "./languages.js";

const docs = new Map(); // path -> { state, saved }
const themeSlot = new Compartment();
let current = null, view = null, look = { dark: true, size: 14 };

const theme = () => [
  EditorView.theme({
    "&": { height: "100%", fontSize: look.size + "px", backgroundColor: look.dark ? "#0e1512" : "#f7faf8", color: look.dark ? "#e6ede9" : "#17201b" },
    ".cm-scroller": { fontFamily: "monospace", lineHeight: "1.5" },
    ".cm-gutters": { backgroundColor: "transparent", border: "none", color: look.dark ? "#6f8078" : "#6f7f77" },
    ".cm-activeLine, .cm-activeLineGutter": { backgroundColor: look.dark ? "#ffffff0a" : "#0000000a" },
    ".cm-cursor": { borderLeftColor: look.dark ? "#5fe0a8" : "#0b6b49", borderLeftWidth: "2px" },
    "&.cm-focused .cm-selectionBackground, .cm-selectionBackground": { backgroundColor: look.dark ? "#2b5a45" : "#bfe8d3" },
    ".cm-panels": { backgroundColor: look.dark ? "#1f2a25" : "#e3ebe7", color: "inherit" },
    ".cm-panel input, .cm-panel button": { fontSize: "15px", minHeight: "36px" },
  }, { dark: look.dark }),
  syntaxHighlighting(look.dark ? oneDarkHighlightStyle : defaultHighlightStyle, { fallback: true }),
];

let timer = 0;
function report() {
  clearTimeout(timer); timer = 0;
  const d = docs.get(current);
  if (d && view) { d.state = view.state; window.Host.changed(current, view.state.doc.toString()); }
}

const makeState = (path, text) => EditorState.create({
  doc: text,
  extensions: [
    lineNumbers(), highlightActiveLine(), highlightActiveLineGutter(), highlightSpecialChars(), drawSelection(), history(), indentOnInput(), bracketMatching(),
    closeBrackets(), autocompletion({ activateOnTyping: false }), highlightSelectionMatches(), search({ top: true }),
    indentUnit.of(detectIndent(path, text)), themeSlot.of(theme()), languageFor(path, StreamLanguage),
    // Phone keyboards would otherwise "correct" code.
    EditorView.contentAttributes.of({ autocapitalize: "off", autocorrect: "off", spellcheck: "false", "aria-label": "Code editor" }),
    keymap.of([...closeBracketsKeymap, ...defaultKeymap, ...searchKeymap, ...historyKeymap, ...completionKeymap, indentWithTab]),
    EditorView.updateListener.of((u) => { if (u.docChanged && !timer) timer = setTimeout(report, 200); }),
  ],
});

window.PP = {
  look(dark, size) { look = { dark, size }; document.body.style.background = dark ? "#0e1512" : "#f7faf8"; if (view) view.dispatch({ effects: themeSlot.reconfigure(theme()) }); },
  /** Shows a file. Its undo history is kept while the editor stays open, unless the text differs from what the app has. */
  open(path, text, line) {
    if (timer) report();
    if (docs.get(current)) docs.get(current).state = view.state;
    let d = docs.get(path);
    if (!d || d.state.doc.toString() !== text.replace(/\r\n?/g, "\n")) { d = { state: makeState(path, text) }; docs.set(path, d); }
    current = path;
    if (!view) view = new EditorView({ state: d.state, parent: document.body }); else view.setState(d.state);
    view.dispatch({ effects: themeSlot.reconfigure(theme()) });
    if (line > 0) { const l = view.state.doc.line(Math.min(line, view.state.doc.lines)); view.dispatch({ selection: { anchor: l.from }, effects: EditorView.scrollIntoView(l.from, { y: "center" }) }); }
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

function indentMoreOrInsert() {
  if (view.state.selection.main.empty) view.dispatch(view.state.replaceSelection(view.state.facet(indentUnit)), { scrollIntoView: true }); else indentMore(view);
}
