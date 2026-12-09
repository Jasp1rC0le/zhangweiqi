const fields = ['expected', 'signed', 'excused', 'waiting', 'unconfirmed', 'contacted']

export function validNightCounts(counts) {
  return fields.every(key => Number.isSafeInteger(counts?.[key]) && counts[key] >= 0)
    && counts.expected === counts.signed + counts.excused + counts.waiting + counts.unconfirmed + counts.contacted
}

export function summarizeNightClasses(classes, date, selectedRoundId, selectedCounts) {
  const totals = { expected: 0, signed: 0, excused: 0, waiting: 0, unconfirmed: 0, contacted: 0, rounds: 0, includesPreviousDate: false }
  for (const item of classes) {
    if (!item.round) continue
    const counts = item.round.id === selectedRoundId ? selectedCounts : item.counts
    for (const field of fields) totals[field] += counts[field]
    totals.rounds++
    if (item.round.date !== date) totals.includesPreviousDate = true
  }
  return totals
}

