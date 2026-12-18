import { ui } from "./uiLanguage";
import { useEffect, useRef } from "react";
import { EditorView, basicSetup } from "codemirror";
import { EditorState } from "@codemirror/state";
import { javascript } from "@codemirror/lang-javascript";
import { json } from "@codemirror/lang-json";
import { python } from "@codemirror/lang-python";
import { rust } from "@codemirror/lang-rust";
import { java } from "@codemirror/lang-java";
import { html } from "@codemirror/lang-html";
import { css } from "@codemirror/lang-css";
import { markdown } from "@codemirror/lang-markdown";
import { sql } from "@codemirror/lang-sql";
import { syntaxHighlighting, HighlightStyle } from "@codemirror/language";
import { tags } from "@lezer/highlight";
function language(path: string) {
  const ext = path.split(".").at(-1)?.toLowerCase();
  switch (ext) {
    case "ts":
    case "tsx":
    case "js":
    case "jsx":
    case "mjs":
    case "cjs":
      return javascript({
        typescript: ext.startsWith("t"),
        jsx: ext.endsWith("x"),
      });
    case "json":
      return json();
    case "py":
      return python();
    case "rs":
      return rust();
    case "java":
      return java();
    case "html":
    case "htm":
    case "xml":
      return html();
    case "css":
      return css();
    case "md":
      return markdown();
    case "sql":
      return sql();
    default:
      return [];
  }
}
export function CodeEditor({
  path,
  value,
  readOnly,
  onChange,
}: {
  path: string;
  value: string;
  readOnly: boolean;
  onChange: (value: string) => void;
}) {
  const host = useRef<HTMLDivElement>(null);
  const view = useRef<EditorView | undefined>(undefined);
  const changed = useRef(onChange);
  changed.current = onChange;
  useEffect(() => {
    if (!host.current) return;
    const editor = new EditorView({
      parent: host.current,
      state: EditorState.create({
        doc: value,
        extensions: [
          basicSetup,
          syntaxHighlighting(
            HighlightStyle.define([
              { tag: tags.keyword, color: "var(--syntax-keyword)" },
              {
                tag: [tags.string, tags.regexp],
                color: "var(--syntax-string)",
              },
              {
                tag: [tags.number, tags.bool, tags.null],
                color: "var(--syntax-number)",
              },
              { tag: tags.comment, color: "var(--muted)", fontStyle: "italic" },
              { tag: tags.variableName, color: "var(--text)" },
              {
                tag: [tags.typeName, tags.className],
                color: "var(--syntax-type)",
              },
            ]),
          ),
          language(path),
          EditorState.readOnly.of(readOnly),
          EditorView.editable.of(!readOnly),
          EditorView.contentAttributes.of({
            "aria-label": ui("Code-Editor"),
            spellcheck: "false",
          }),
          EditorView.updateListener.of((update) => {
            if (update.docChanged) changed.current(update.state.doc.toString());
          }),
          EditorView.theme({
            "&": {
              height: "100%",
              fontSize: "11px",
              color: "var(--text)",
              backgroundColor: "var(--bg)",
            },
            ".cm-scroller": {
              overflow: "auto",
              fontFamily: "Cascadia Code, Consolas, monospace",
              lineHeight: "1.7",
            },
            ".cm-content": { padding: "12px 0" },
            ".cm-gutters": {
              backgroundColor: "var(--bg)",
              color: "var(--muted)",
              borderRight: "1px solid var(--border)",
            },
            ".cm-activeLine": {
              backgroundColor:
                "color-mix(in srgb, var(--accent) 5%, transparent)",
            },
            ".cm-activeLineGutter": { backgroundColor: "var(--hover)" },
            "&.cm-focused": { outline: "none" },
            ".cm-cursor": { borderLeftColor: "var(--accent)" },
            ".cm-selectionBackground,&.cm-focused .cm-selectionBackground": {
              backgroundColor:
                "color-mix(in srgb, var(--accent) 25%, transparent)",
            },
            ".cm-panels": {
              backgroundColor: "var(--panel)",
              color: "var(--text)",
            },
            ".cm-search": { fontSize: "11px" },
            ".cm-search input": {
              backgroundColor: "var(--bg)",
              color: "var(--text)",
            },
          }),
        ],
      }),
    });
    view.current = editor;
    return () => {
      view.current = undefined;
      editor.destroy();
    };
  }, [path, readOnly]);
  useEffect(() => {
    const editor = view.current;
    if (editor && editor.state.doc.toString() !== value)
      editor.dispatch({
        changes: { from: 0, to: editor.state.doc.length, insert: value },
      });
  }, [value]);
  return <div className="code-editor" ref={host} />;
}
