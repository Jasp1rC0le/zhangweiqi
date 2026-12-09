import { shallowRef } from 'vue'

export const answerFormatting = shallowRef(null)
let request

export function loadAnswerFormatting() {
  request ??= import('./formattedAnswer.js')
    .then(formatting => {
      answerFormatting.value = formatting
      return formatting
    })
    .catch(() => {
      request = undefined
      return null
    })
  return request
}
