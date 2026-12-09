const visibleReplies = new WeakMap()

function showNewText(element) {
  const current = (element.textContent || '').trimEnd()
  const previous = visibleReplies.get(element) || ''
  visibleReplies.set(element, current)
  if (current.length <= previous.length || !current.startsWith(previous)
      || !window.matchMedia('(prefers-reduced-motion: no-preference)').matches) return

  // Apply ink only to the tail of sanitized prose. Completed Markdown and its links stay intact.
  const start = Math.max(previous.length, current.length - 36)
  const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT)
  const tails = []
  let position = 0
  for (let node = walker.nextNode(); node; node = walker.nextNode()) {
    const next = position + node.length
    if (next > start && position < current.length && !node.parentElement.closest('a,pre,code,table')) {
      let offset = Math.max(0, start - position)
      if (offset > 0 && /[\uDC00-\uDFFF]/.test(node.data[offset])) offset++
      if (node.data.slice(offset).trim()) tails.push({ node, offset })
    }
    position = next
  }

  let order = 0
  for (const { node, offset } of tails) {
    const tail = offset ? node.splitText(offset) : node
    const text = Array.from(tail.data)
    const fragments = document.createDocumentFragment()
    for (let index = 0; index < text.length; index += 9) {
      const span = document.createElement('span')
      span.className = 'answer-ink-fragment'
      span.style.setProperty('--ink-delay', `${Math.min(order++, 3) * 24}ms`)
      span.textContent = text.slice(index, index + 9).join('')
      fragments.append(span)
    }
    tail.replaceWith(fragments)
  }
}

export const streamInk = {
  mounted: showNewText,
  updated(element, { value, oldValue }) {
    if (value !== oldValue) showNewText(element)
  },
}
