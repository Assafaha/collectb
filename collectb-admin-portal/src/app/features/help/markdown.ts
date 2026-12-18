/**
 * Renders the small part of Markdown the guides use: headings, paragraphs, ordered and unordered
 * lists, bold, inline code and links. Raw HTML is shown as text.
 */
export function renderMarkdown(source: string): string {
  const html: string[] = [];
  let paragraph: string[] = [];
  let list: 'ul' | 'ol' | null = null;

  const closeParagraph = () => {
    if (paragraph.length) html.push(`<p>${inline(paragraph.join(' '))}</p>`);
    paragraph = [];
  };
  const closeList = () => {
    if (list) html.push(`</${list}>`);
    list = null;
  };

  for (const line of source.split(/\r?\n/)) {
    const heading = /^(#{1,3})\s+(.*)$/.exec(line);
    const item = /^(?:([-*])|\d+\.)\s+(.*)$/.exec(line);
    if (heading) {
      closeParagraph();
      closeList();
      const level = heading[1].length;
      html.push(`<h${level}>${inline(heading[2])}</h${level}>`);
    } else if (item) {
      closeParagraph();
      const kind = item[1] ? 'ul' : 'ol';
      if (list !== kind) {
        closeList();
        html.push(`<${kind}>`);
        list = kind;
      }
      html.push(`<li>${inline(item[2])}</li>`);
    } else if (!line.trim()) {
      closeParagraph(); // a list stays open: the next line may be its next item
    } else if (list && /^\s/.test(line)) {
      const last = html.length - 1;
      html[last] = html[last].replace(/<\/li>$/, () => ` ${inline(line.trim())}</li>`);
    } else {
      closeList();
      paragraph.push(line.trim());
    }
  }
  closeParagraph();
  closeList();
  return html.join('\n');
}

function inline(text: string): string {
  const escaped = text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  // the odd parts are code spans, which are left as they are
  return escaped
    .split(/`([^`]+)`/)
    .map((part, index) =>
      index % 2
        ? `<code>${part}</code>`
        : part
            .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
            .replace(/\[([^\]]+)\]\(((?:https:\/\/|\/)[^)\s]*)\)/g, '<a href="$2">$1</a>'),
    )
    .join('');
}
