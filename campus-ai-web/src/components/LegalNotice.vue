<script setup>
import '@/styles/legal-notice.css'
import { PUBLIC_SITE_DEFAULTS } from '@/config/publicSite'
const operator = (import.meta.env.VITE_PUBLIC_OPERATOR || '').trim() || PUBLIC_SITE_DEFAULTS.operator
const filing = (import.meta.env.VITE_ICP_FILING || '').trim() || PUBLIC_SITE_DEFAULTS.filing
const psb = (import.meta.env.VITE_PSB_FILING || '').trim() || PUBLIC_SITE_DEFAULTS.psb
const psbCode = psb.replace(/\D/g, '')
</script>

<template>
  <div class="legal-notice">
    <span v-if="operator">运营主体：{{ operator }}</span>
    <a v-if="filing" href="https://beian.miit.gov.cn/" target="_blank" rel="noopener noreferrer">{{ filing }}</a>
    <span>{{ PUBLIC_SITE_DEFAULTS.phase }}</span>
    <a v-if="psb && /^\d{14}$/.test(psbCode)" class="psb-filing" :href="`https://beian.mps.gov.cn/#/query/webSearch?code=${psbCode}`" target="_blank" rel="noopener noreferrer"><img src="/psb-filing.png" width="18" height="18" alt="" aria-hidden="true" /><span>{{ psb }}</span></a>
  </div>
</template>
