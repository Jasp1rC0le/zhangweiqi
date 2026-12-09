import test from 'node:test'
import assert from 'node:assert/strict'
import { failedKnowledgeReason } from '../src/utils/failedKnowledgeJobs.js'

test('failure summaries retain precise causes and do not invent a cause for legacy records', () => {
  for (const [lastError, expected] of [
    ['官网读取失败：官网响应超时，未取得网页内容', '官网响应超时，未取得内容'],
    ['官网读取失败：连接官网超时，未取得网页内容', '连接官网超时'],
    ['官网读取失败：官网域名解析失败', '官网域名解析失败'],
    ['官网读取失败：官网安全连接校验失败，未降低安全校验', '官网安全连接校验失败'],
    ['官网读取失败：网页返回状态 403；跳转链接请提交最终地址', '网页返回状态 403；跳转链接请提交最终地址'],
    ['官网读取失败：网页读取失败，请检查链接或改用文件上传', '历史读取失败，未记录具体原因'],
    ['官网读取失败：仅允许已配置的学校官网HTTPS链接', '来源地址不在自动同步范围内'],
    ['官网读取失败：该页面未定位独立正文，请人工核对', '未找到独立正文，待人工核对'],
  ]) assert.equal(failedKnowledgeReason({ lastError }), expected)
})
