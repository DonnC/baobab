import { BaobabDocument } from '../../data-access/models/baobab-api.models';

const EXCEPTION_LOG_DOCUMENT_TYPE = 'ExceptionLog';
const HTML_FIELDS = ['request_details', 'snapshot', 'stack_trace'] as const;

const escapeHtml = (value: string): string =>
  value
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');

const isJsonLike = (value: string): boolean => {
  const trimmed = value.trim();
  return (trimmed.startsWith('{') && trimmed.endsWith('}'))
    || (trimmed.startsWith('[') && trimmed.endsWith(']'));
};

const tryPrettyJson = (value: string): string | null => {
  if (!isJsonLike(value)) {
    return null;
  }

  try {
    return JSON.stringify(JSON.parse(value), null, 2);
  } catch {
    return null;
  }
};

const highlightJson = (value: string): string =>
  escapeHtml(value).replace(
    /&quot;([^&]|&(?!quot;))+&quot;(?=\s*:)|&quot;([^&]|&(?!quot;))+&quot;|-?\b\d+(?:\.\d+)?\b|\btrue\b|\bfalse\b|\bnull\b/g,
    token => {
      if (token.startsWith('&quot;') && token.endsWith('&quot;')) {
        return `<span style="color:#93c5fd;">${token}</span>`;
      }
      if (token === 'true' || token === 'false') {
        return `<span style="color:#f9a8d4;">${token}</span>`;
      }
      if (token === 'null') {
        return `<span style="color:#c4b5fd;">${token}</span>`;
      }
      return `<span style="color:#fcd34d;">${token}</span>`;
    }
  );

const renderCodeBlock = (content: string, language: 'json' | 'text'): string => {
  const highlighted = language === 'json'
    ? highlightJson(content)
    : escapeHtml(content);
  const label = language === 'json' ? 'JSON' : 'TEXT';

  return [
    '<div style="border:1px solid #dbe4f0;border-radius:14px;overflow:hidden;background:#0f172a;">',
    `<div style="padding:8px 12px;border-bottom:1px solid rgba(148,163,184,0.2);font-size:11px;font-weight:700;letter-spacing:0.18em;text-transform:uppercase;color:#94a3b8;">${label}</div>`,
    `<pre style="margin:0;padding:16px;white-space:pre-wrap;word-break:break-word;overflow:auto;font-family:'JetBrains Mono','Fira Code','Cascadia Code',monospace;font-size:12px;line-height:1.65;color:#e2e8f0;background:#0f172a;">${highlighted}</pre>`,
    '</div>'
  ].join('');
};

const toRichText = (value: unknown): string => {
  const raw = typeof value === 'string'
    ? value
    : value == null
      ? ''
      : JSON.stringify(value, null, 2);

  if (!raw.trim()) {
    return '';
  }

  const prettyJson = tryPrettyJson(raw);
  return renderCodeBlock(prettyJson ?? raw, prettyJson ? 'json' : 'text');
};

export const formatExceptionLogRecordForDisplay = (
  documentType: string,
  record: BaobabDocument | null
): BaobabDocument | null => {
  if (!record || documentType !== EXCEPTION_LOG_DOCUMENT_TYPE) {
    return record;
  }

  const formatted = { ...record };
  for (const field of HTML_FIELDS) {
    formatted[field] = toRichText(record[field]);
  }
  return formatted;
};
