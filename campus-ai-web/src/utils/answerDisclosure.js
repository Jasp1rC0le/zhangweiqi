import { answerReferences } from './answerSource.js'
import { answerDisclosure, plainDisclosedAnswerText, referenceLabel, safeExternalUrl } from './answerPresentation.js'

export { answerDisclosure }

export function disclosedAnswerText(message) {
  const answer = plainDisclosedAnswerText(message)
  const references = answerReferences(message).flatMap(reference => {
    const { kind, source } = reference
    const url = safeExternalUrl(kind === '资料' ? source.sourceUrl : source.url)
    const title = String(source.title || '').replace(/\s+/g, ' ').trim()
    return url ? [`[${referenceLabel(reference)}] ${title ? `${title} ` : ''}${url}`] : []
  })
  return references.length ? `${answer}\n\n参考来源\n${references.join('\n')}` : answer
}
