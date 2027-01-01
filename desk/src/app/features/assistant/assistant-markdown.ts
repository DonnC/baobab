/**
 * Renders the small markdown subset assistant answers use: headings, paragraphs, lists, tables, code blocks, inline
 * code, bold, italics and links. Text is escaped first, so model output can never inject markup; links must be http(s)
 * or Desk-relative. Angular's sanitizer still runs on the result.
 */
export function renderAssistantMarkdown(source: string): string {
  const lines = (source ?? '').replace(/\r\n/g, '\n').split('\n');
  const html: string[] = [];
  let list: 'ul' | 'ol' | null = null;
  let paragraph: string[] = [];
  let code: string[] | null = null;
  let table: string[][] = [];

  const closeParagraph = () => {
    if (paragraph.length) html.push(`<p>${inline(paragraph.join(' '))}</p>`);
    paragraph = [];
  };
  const closeList = () => {
    if (list) html.push(`</${list}>`);
    list = null;
  };
  const closeTable = () => {
    if (table.length) html.push(renderTable(table));
    table = [];
  };

  for (const line of lines) {
    if (!code && /^\s*\|.*\|\s*$/.test(line)) {
      closeParagraph(); closeList();
      table.push(cells(line));
      continue;
    }
    closeTable();
    if (code) {
      if (line.trim().startsWith('```')) {
        html.push(`<pre><code>${escape(code.join('\n'))}</code></pre>`);
        code = null;
      } else {
        code.push(line);
      }
      continue;
    }
    if (line.trim().startsWith('```')) {
      closeParagraph(); closeList();
      code = [];
      continue;
    }
    const heading = /^(#{1,4})\s+(.*)$/.exec(line);
    const bullet = /^\s*[-*]\s+(.*)$/.exec(line);
    const numbered = /^\s*\d+[.)]\s+(.*)$/.exec(line);
    if (heading) {
      closeParagraph(); closeList();
      const level = Math.min(heading[1].length + 2, 6);
      html.push(`<h${level}>${inline(heading[2])}</h${level}>`);
    } else if (bullet || numbered) {
      closeParagraph();
      const kind = bullet ? 'ul' : 'ol';
      if (list !== kind) { closeList(); html.push(`<${kind}>`); list = kind; }
      html.push(`<li>${inline((bullet ?? numbered)![1])}</li>`);
    } else if (!line.trim()) {
      closeParagraph(); closeList();
    } else {
      closeList();
      paragraph.push(line.trim());
    }
  }
  if (code) html.push(`<pre><code>${escape(code.join('\n'))}</code></pre>`);
  closeTable(); closeParagraph(); closeList();
  return html.join('');
}

function cells(line: string): string[] {
  return line.trim().replace(/^\|/, '').replace(/\|$/, '').split('|').map(cell => cell.trim());
}

/** A header row, an optional |---| divider, then body rows; without a divider every row is body. */
function renderTable(rows: string[][]): string {
  const divider = rows.length > 1 && rows[1].every(cell => /^:?-{2,}:?$/.test(cell));
  const head = divider ? rows[0] : null;
  const body = divider ? rows.slice(2) : rows;
  const row = (cells: string[], tag: 'th' | 'td') => `<tr>${cells.map(cell => `<${tag}>${inline(cell)}</${tag}>`).join('')}</tr>`;
  return `<table>${head ? `<thead>${row(head, 'th')}</thead>` : ''}<tbody>${body.map(cells => row(cells, 'td')).join('')}</tbody></table>`;
}

function inline(text: string): string {
  const parts = text.split(/(`[^`]+`)/g);
  return parts.map(part => {
    if (part.startsWith('`') && part.endsWith('`') && part.length > 1) return `<code>${escape(part.slice(1, -1))}</code>`;
    return escape(part)
      .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
      .replace(/(^|[^*])\*([^*\s][^*]*)\*/g, '$1<em>$2</em>')
      .replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, (_match, label: string, href: string) => link(label, href));
  }).join('');
}

/**
 * Only Desk's own pages become links. A reply can be steered by text in a record, so a link to another site could
 * carry data out in one click; those are shown as text, which a person can still copy on purpose.
 */
function link(label: string, href: string): string {
  const decoded = href.replace(/&amp;/g, '&');
  if (/^\/(?![\/\\])/.test(decoded) && !/[\\\u0000-\u001f]/.test(decoded)) return `<a href="${href}">${label}</a>`;
  if (typeof location !== 'undefined' && /^https?:\/\//i.test(decoded)) {
    try {
      if (new URL(decoded).origin === location.origin) return `<a href="${href}">${label}</a>`;
    } catch { /* not a URL: text */ }
  }
  return `${label} (${href})`;
}

function escape(text: string): string {
  return text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}
