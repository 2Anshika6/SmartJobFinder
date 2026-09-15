import type { ReactNode } from 'react'

function escapeRegExp(s: string): string {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

/** Wraps every occurrence of any evidence span in <mark> — the "every claim traces back to a span of source
 *  text" promise, made visible. Longer spans first, so a short span nested inside a longer one doesn't split
 *  the longer one's highlight in half. */
export function highlightEvidence(text: string, spans: string[]): ReactNode {
  const unique = [...new Set(spans.filter((s) => s.trim().length > 0))].sort((a, b) => b.length - a.length)
  if (unique.length === 0) return text

  const pattern = new RegExp(`(${unique.map(escapeRegExp).join('|')})`, 'gi')
  const parts = text.split(pattern)
  const lowerSpans = new Set(unique.map((s) => s.toLowerCase()))

  return parts.map((part, i) =>
    lowerSpans.has(part.toLowerCase()) ? (
      <mark key={i} className="rounded bg-amber-200 px-0.5 dark:bg-amber-500/40">
        {part}
      </mark>
    ) : (
      <span key={i}>{part}</span>
    ),
  )
}
