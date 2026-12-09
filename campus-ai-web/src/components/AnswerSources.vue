<script setup>
import { computed, watch } from 'vue'
import { ArrowDown, TopRight } from '@element-plus/icons-vue'
import { referenceLabel, safeExternalUrl } from '@/utils/answerPresentation'
import { answerFormatting, loadAnswerFormatting } from '@/utils/answerFormatting'
import { knowledgeSourceStatus } from '@/utils/knowledgeSourceStatus'

const props = defineProps({
  message: { type: Object, required: true },
  featured: { type: Object, default: null },
  references: { type: Array, default: null },
  additional: Boolean,
})
const webSourceLabels = {
  OFFICIAL_ARTICLE: '官网正文',
  OFFICIAL_INDEX_LINK: '官网入口 · 原文未核',
  OFFICIAL_ATTACHMENT_INDEX: '官网附件目录',
  SEARCH_SUMMARY: '搜索摘要 · 原文未核',
}
watch(() => !props.references && props.message.role === 'assistant'
  && !props.message.streaming && !props.message.interrupted
  && Boolean(props.message.sources?.length || props.message.webSources?.length), needsFormatting => {
  if (needsFormatting) void loadAnswerFormatting()
}, { immediate: true })

const entries = computed(() => (props.references ?? answerFormatting.value?.answerReferences(props.message) ?? []).map(reference => {
  const { source, kind, numbers } = reference
  const key = `${kind}-${numbers[0]}`
  const label = referenceLabel(reference)
  const featured = props.featured?.kind === kind && numbers.includes(props.featured.number)
  if (kind === '资料') return {
    key, label, featured,
    title: source.title || '本校参考资料', url: safeExternalUrl(source.sourceUrl),
    department: source.sourceDepartment || '校内资料库', published: source.publishedAt,
    status: knowledgeSourceStatus(source),
    caution: source.documentStatus === 'ARCHIVED' || source.reviewStatus === 'DUE'
      || ['NOT_YET_EFFECTIVE', 'EXPIRED', 'EXPIRY_UNVERIFIED'].includes(source.businessStatus),
  }
  const url = safeExternalUrl(source.url)
  const evidence = typeof source.evidence === 'string' && Object.hasOwn(webSourceLabels, source.evidence)
    ? source.evidence : ''
  const title = evidence === 'OFFICIAL_INDEX_LINK' ? source.destinationTitle || '官网查询链接' : source.title || '公开网页'
  return { key, label, featured, title, url,
    evidence, evidenceLabel: webSourceLabels[evidence] || '网页来源',
    department: url ? new URL(url).hostname.replace(/^www\./, '') : '',
    published: ['OFFICIAL_ARTICLE', 'OFFICIAL_ATTACHMENT_INDEX'].includes(evidence) ? source.publishedDate : null,
    caution: evidence === 'OFFICIAL_INDEX_LINK' || evidence === 'OFFICIAL_ATTACHMENT_INDEX' || evidence === 'SEARCH_SUMMARY' }
}))
const groups = computed(() => {
  const primary = entries.value.find(entry => entry.featured && entry.url)
  const remaining = entries.value.filter(entry => entry !== primary)
  const result = []
  if (primary) result.push({ key: 'primary', entries: [primary], expandable: false })
  if (remaining.length) result.push({
    key: 'references', entries: remaining, expandable: props.additional || Boolean(primary) || remaining.length > 1,
    caption: props.additional || primary ? '更多资料' : '参考资料',
    cautions: remaining.filter(entry => entry.caution).length,
  })
  return result
})
const regionId = computed(() => props.featured
  ? `sources-${props.message.id}-${props.featured.kind}-${props.featured.number}`
  : `sources-${props.message.id}`)
function formatSourceDate(value) {
  if (!value) return ''
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '' : new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit',
  }).format(date)
}
</script>

<template>
  <section v-if="groups.length" :id="regionId" class="answer-sources"
    :class="{ 'has-featured': groups[0].key === 'primary' }" aria-label="回答参考资料">
    <component v-for="group in groups" :is="group.expandable ? 'details' : 'div'" :key="group.key" class="sources-disclosure">
      <summary v-if="group.expandable">
        <span>{{ group.caption }} <span class="source-count">{{ group.entries.length }} 条</span></span>
        <span v-if="group.cautions" class="source-caution">{{ group.cautions }} 条待核对</span>
        <ArrowDown class="source-chevron" aria-hidden="true" />
      </summary>
      <ul class="answer-source-list">
        <li v-for="entry in group.entries" :key="entry.key">
          <component :is="entry.url ? 'a' : 'div'" class="answer-source-link"
            :class="{ 'is-featured': group.key === 'primary' }"
            :href="entry.url || undefined" :target="entry.url ? '_blank' : undefined" :rel="entry.url ? 'noopener noreferrer' : undefined">
            <span v-if="group.key !== 'primary'" class="source-number">{{ entry.label }}</span>
            <span class="answer-source-info">
              <span class="answer-source-title">
                <span v-if="group.key === 'primary'" class="featured-source-number">{{ entry.label }}</span>{{ entry.title }}
              </span>
              <span class="answer-source-meta">
                <span v-if="entry.evidenceLabel" class="source-evidence" :data-evidence="entry.evidence || undefined">{{ entry.evidenceLabel }}</span>
                <span v-if="entry.department">{{ entry.department }}</span>
                <span v-if="formatSourceDate(entry.published)">发布于 {{ formatSourceDate(entry.published) }}</span>
              </span>
              <span v-if="entry.status" class="answer-source-status" :class="{ 'needs-review': entry.caution }">{{ entry.status }}</span>
            </span>
            <TopRight v-if="entry.url" class="source-open" aria-hidden="true" />
          </component>
        </li>
      </ul>
    </component>
  </section>
</template>

<style scoped>
.answer-sources { --source-line: var(--page-line, var(--assistant-line, #d5deed)); margin-top: 14px; border-top: 1px solid var(--source-line); color: var(--assistant-muted, #5b6d86); font-size: 13px; line-height: 1.5; }
.answer-sources.has-featured { margin-top: 0; border-top: 0; }
.sources-disclosure { min-width: 0; }
.sources-disclosure + .sources-disclosure { border-top: 1px solid var(--source-line); }
summary { display: flex; align-items: center; gap: 6px 10px; flex-wrap: wrap; min-height: 44px; padding: 6px 0; cursor: pointer; list-style: none; font-weight: 600; }
summary::-webkit-details-marker { display: none; }
.source-count { margin-left: 5px; font-weight: 400; font-variant-numeric: tabular-nums; }
.source-caution { color: #83521d; font-weight: 500; font-size: 12px; }
.source-chevron { width: 14px; height: 14px; margin-left: auto; flex-shrink: 0; transition: transform 160ms ease-out; }
details[open] .source-chevron { transform: rotate(180deg); }
.answer-source-list { margin: 0; padding: 0; list-style: none; }
.answer-source-list li + li { border-top: 1px solid var(--source-line); }
.answer-source-link { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; align-items: start; gap: 8px; min-width: 0; min-height: 44px; padding: 10px 0; color: var(--assistant-accent-hover, #204c92); text-decoration: none; border-radius: 4px; overflow-wrap: anywhere; }
.answer-source-link.is-featured { grid-template-columns: minmax(0, 1fr) auto; padding-inline: 2px; }
div.answer-source-link { color: var(--assistant-ink, #27374d); }
.source-number { max-width: 9ch; padding-block-start: 2px; color: var(--assistant-muted, #5b6d86); font-size: 12px; font-variant-numeric: tabular-nums; }
.answer-source-info { display: grid; min-width: 0; gap: 4px; }
.answer-source-title { font-size: 14px; font-weight: 600; }
.featured-source-number {
  margin-inline-end: 8px;
  color: var(--assistant-muted, #5b6d86);
  font-size: 12px;
  font-weight: 500;
  white-space: nowrap;
}
.is-featured .answer-source-info { display: flex; flex-wrap: wrap; align-items: baseline; gap: 4px 10px; }
.is-featured .answer-source-title { flex-basis: 100%; text-wrap: pretty; }
.source-open { width: 14px; height: 14px; margin-top: 3px; }
a.answer-source-link:hover .answer-source-title { text-decoration: underline; text-underline-offset: 4px; }
summary:focus-visible, .answer-source-link:focus-visible { outline: 2px solid var(--assistant-accent, #245bba); outline-offset: 3px; }
.answer-source-meta { display: flex; flex-wrap: wrap; align-items: baseline; gap: 3px 10px; color: var(--assistant-muted, #5b6d86); font-size: 12px; }
.source-evidence { font-weight: 600; }
.source-evidence[data-evidence='OFFICIAL_ARTICLE'] { color: #19614f; }
.source-evidence[data-evidence='OFFICIAL_INDEX_LINK'],
.source-evidence[data-evidence='OFFICIAL_ATTACHMENT_INDEX'],
.source-evidence[data-evidence='SEARCH_SUMMARY'] { color: #83521d; }
.answer-source-status { color: var(--assistant-muted, #5b6d86); font-size: 12px; }
.needs-review { color: #83521d; }
@media (prefers-reduced-motion: reduce) { .source-chevron { transition: none; } }
</style>
