export const patternPoints = Array.from({ length: 9 }, (_, index) => ({
  x: (index % 3 + .5) * 100 / 3,
  y: (Math.floor(index / 3) + .5) * 100 / 3,
}))

const hitRadius = 10 // Percentage of the board width, about 22 px on the standard board.

export function dotsAlongSegment(from, to) {
  const dx = to.x - from.x
  const dy = to.y - from.y
  const lengthSquared = dx * dx + dy * dy
  if (!lengthSquared) return []

  const hits = []
  patternPoints.forEach((point, index) => {
    const offsetX = point.x - from.x
    const offsetY = point.y - from.y
    const projection = (offsetX * dx + offsetY * dy) / lengthSquared
    const position = Math.min(1, Math.max(0, projection))
    const distanceX = offsetX - position * dx
    const distanceY = offsetY - position * dy
    if (distanceX * distanceX + distanceY * distanceY <= hitRadius * hitRadius) {
      hits.push({ dot: index + 1, position })
    }
  })
  return hits.sort((first, second) => first.position - second.position).map(hit => hit.dot)
}

export function appendPatternDots(pattern, dots) {
  const next = [...pattern]
  for (const dot of dots) {
    if (!dot || next.includes(dot)) continue
    const last = next.at(-1)
    if (last) {
      const lastRow = Math.floor((last - 1) / 3)
      const lastCol = (last - 1) % 3
      const row = Math.floor((dot - 1) / 3)
      const col = (dot - 1) % 3
      if ((Math.abs(row - lastRow) === 2 || Math.abs(col - lastCol) === 2)
          && (row + lastRow) % 2 === 0 && (col + lastCol) % 2 === 0) {
        const midpoint = (row + lastRow) / 2 * 3 + (col + lastCol) / 2 + 1
        if (!next.includes(midpoint)) next.push(midpoint)
      }
    }
    next.push(dot)
  }
  return next
}
