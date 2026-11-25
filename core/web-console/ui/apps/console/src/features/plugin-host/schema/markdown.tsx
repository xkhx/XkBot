/**
 * 受限 markdown 子集（API-CONTRACT §7.3 markdown 节点）：
 * 段落、**粗体**、*斜体* / _斜体_、`行内代码`、[链接](url)、无序（- / *）与有序（1.）列表。
 * 不解析、不渲染任何 HTML：全部输出为 React 文本节点（自动转义）。
 * 链接只允许站内路径（/…，走客户端路由）与 http(s) / mailto；其他协议（javascript: 等）按纯文本显示。
 */
import { Fragment, type ReactNode } from "react";
import { InternalLink } from "../nav";
import s from "./schema.module.css";

export type MdBlock =
  | { kind: "p"; text: string }
  | { kind: "ul"; items: string[] }
  | { kind: "ol"; items: string[]; start: number };

const UL = /^\s*[-*+]\s+(.*)$/;
const OL = /^\s*(\d{1,6})[.)]\s+(.*)$/;

/** 拆成块：空行分段；连续列表项合并为一个列表 */
export function parseBlocks(src: string): MdBlock[] {
  const out: MdBlock[] = [];
  let para: string[] = [];
  const flush = () => { if (para.length) { out.push({ kind: "p", text: para.join(" ") }); para = []; } };
  for (const line of String(src ?? "").replace(/\r\n?/g, "\n").split("\n")) {
    const ul = UL.exec(line), ol = OL.exec(line);
    if (!line.trim()) { flush(); continue; }
    if (ul) {
      flush();
      const last = out[out.length - 1];
      if (last?.kind === "ul") last.items.push(ul[1]); else out.push({ kind: "ul", items: [ul[1]] });
      continue;
    }
    if (ol) {
      flush();
      const last = out[out.length - 1];
      if (last?.kind === "ol") last.items.push(ol[2]); else out.push({ kind: "ol", items: [ol[2]], start: Number(ol[1]) });
      continue;
    }
    // 列表项的续行
    const last = out[out.length - 1];
    if (!para.length && last && last.kind !== "p" && /^\s{2,}\S/.test(line)) { last.items[last.items.length - 1] += " " + line.trim(); continue; }
    para.push(line.trim());
  }
  flush();
  return out;
}

export type MdInline =
  | { t: "text"; v: string }
  | { t: "code"; v: string }
  | { t: "strong"; c: MdInline[] }
  | { t: "em"; c: MdInline[] }
  | { t: "link"; href: string; c: MdInline[] };

const TOKEN = /(`+)([^`]*?)\1|\*\*(.+?)\*\*|__(.+?)__|\*(?!\s)(.+?)\*|(?<![A-Za-z0-9])_(?!\s)(.+?)_(?![A-Za-z0-9])|\[([^\]]+)\]\(([^)\s]+)\)/g;

export function parseInline(src: string): MdInline[] {
  const out: MdInline[] = [];
  let last = 0;
  for (const m of src.matchAll(TOKEN)) {
    const i = m.index ?? 0;
    if (i > last) out.push({ t: "text", v: src.slice(last, i) });
    if (m[1]) out.push({ t: "code", v: m[2] });
    else if (m[3] ?? m[4]) out.push({ t: "strong", c: parseInline(m[3] ?? m[4]) });
    else if (m[5] ?? m[6]) out.push({ t: "em", c: parseInline(m[5] ?? m[6]) });
    else if (m[7]) out.push({ t: "link", href: m[8], c: parseInline(m[7]) });
    last = i + m[0].length;
  }
  if (last < src.length) out.push({ t: "text", v: src.slice(last) });
  return out;
}

/** 链接白名单：站内绝对路径 / http(s) / mailto */
export function safeHref(href: string): { internal: boolean; href: string } | null {
  const h = href.trim();
  if (/^\/(?!\/)/.test(h) && !h.includes("\\")) return { internal: true, href: h };
  if (/^(https?:\/\/|mailto:)/i.test(h)) return { internal: false, href: h };
  return null;
}

function renderInline(nodes: MdInline[]): ReactNode {
  return nodes.map((n, i) => {
    switch (n.t) {
      case "text": return <Fragment key={i}>{n.v}</Fragment>;
      case "code": return <code key={i} className={s.mdCode}>{n.v}</code>;
      case "strong": return <strong key={i}>{renderInline(n.c)}</strong>;
      case "em": return <em key={i}>{renderInline(n.c)}</em>;
      case "link": {
        const ok = safeHref(n.href);
        if (!ok) return <Fragment key={i}>{renderInline(n.c)}</Fragment>;
        return ok.internal
          ? <InternalLink key={i} to={ok.href} className={s.mdLink}>{renderInline(n.c)}</InternalLink>
          : <a key={i} href={ok.href} target="_blank" rel="noopener noreferrer nofollow" className={s.mdLink}>{renderInline(n.c)}</a>;
      }
    }
  });
}

export function Markdown({ text }: { text: string }) {
  return (
    <div className={s.md}>
      {parseBlocks(text).map((b, i) =>
        b.kind === "p" ? <p key={i}>{renderInline(parseInline(b.text))}</p>
          : b.kind === "ul" ? <ul key={i}>{b.items.map((it, j) => <li key={j}>{renderInline(parseInline(it))}</li>)}</ul>
          : <ol key={i} start={b.start}>{b.items.map((it, j) => <li key={j}>{renderInline(parseInline(it))}</li>)}</ol>)}
    </div>
  );
}
