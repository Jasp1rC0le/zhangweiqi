import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parse, compileTemplate, compileStyle } from '@vue/compiler-sfc'
import postcss from 'postcss'

const globalCss = postcss.parse(readFileSync(new URL('../src/styles/landing-depth.css', import.meta.url), 'utf8'))
const scene = parse(readFileSync(new URL('../src/components/LandingDepthScene.vue', import.meta.url), 'utf8')).descriptor
const sceneCss = postcss.parse(scene.styles[0].content)
const prefix = 'html:root body .landing.apple-home.depth-home '
function style(root, selector, width) {
  const values = {}
  root.walkRules(rule => {
    if (!rule.selectors.includes(selector)) return
    for (let parent = rule.parent; parent?.type !== 'root'; parent = parent.parent) {
      if (parent.name === 'keyframes') return
      if (parent.name !== 'media') continue
      if (/prefers-reduced-motion/.test(parent.params)) return
      if ([...parent.params.matchAll(/(min|max)-width:\s*(\d+)px/g)].some(([, bound, size]) => bound === 'max' ? width > Number(size) : width < Number(size))) return
    }
    rule.walkDecls(declaration => { values[declaration.prop] = declaration.value })
  })
  return values
}
function length(value, width) {
  if (/^\d+(?:\.\d+)?px$/.test(value)) return parseFloat(value)
  const parts = value.match(/^clamp\(([\d.]+)px,([\d.]+)vw,([\d.]+)px\)$/)
  assert.ok(parts, value)
  return Math.max(Number(parts[1]), Math.min(width * Number(parts[2]) / 100, Number(parts[3])))
}
const widths = [320, 360, 375, 393, 430, 540, 760, 767]
test('phone hero places copy, illustration and demo in separate normal-flow blocks', () => {
  for (const width of widths) {
    const hero = style(globalCss, prefix + '.hero', width)
    assert.equal(hero.display, 'flex'); assert.equal(hero['flex-direction'], 'column')
    for (const selector of ['.hero-visual', '.hero-demo']) {
      const item = style(globalCss, prefix + selector, width)
      assert.equal(item.position, 'relative'); assert.equal(item.inset, 'auto')
      assert.equal(item['grid-row'], 'auto'); assert.equal(item.transform, 'none')
      assert.equal(item.width, '100%')
    }
  }
})
test('mobile mark projects wholly inside its own stage without desktop scale compensation', () => {
  const radians = degrees => degrees * Math.PI / 180
  for (const width of widths) {
    const gutter = width < 360 ? 18 : 22, stageWidth = width - gutter * 2
    const stageHeight = length(style(globalCss, prefix + '.hero-visual', width).height, width)
    const object = style(sceneCss, '.depth-object', width), stage = style(sceneCss, '.depth-scene', width)
    assert.equal(stage['min-height'], '0'); assert.equal(object.scale, '1')
    const transform = object.transform.match(/^translate\(-50%,-50%\) rotateX\(([-\d.]+)deg\) rotateY\(([-\d.]+)deg\) rotateZ\(([-\d.]+)deg\) scale\(([\d.]+)\)$/)
    assert.ok(transform, object.transform)
    const [rx, ry, rz] = transform.slice(1, 4).map(Number).map(radians), scale = Number(transform[4]), perspective = parseFloat(stage.perspective)
    for (const x of [-160, 160]) for (const y of [-160, 160]) for (const z of [-.5, 24]) {
      const sx = x * scale, sy = y * scale, sz = z * scale
      const zx = sx * Math.cos(rz) - sy * Math.sin(rz), zy = sx * Math.sin(rz) + sy * Math.cos(rz)
      const yx = zx * Math.cos(ry) + sz * Math.sin(ry), yz = -zx * Math.sin(ry) + sz * Math.cos(ry)
      const xy = zy * Math.cos(rx) - yz * Math.sin(rx), xz = zy * Math.sin(rx) + yz * Math.cos(rx)
      const factor = perspective / (perspective - xz)
      const projectedX = stageWidth / 2 + yx * factor
      const projectedY = stageHeight / 2 + (stageHeight * parseFloat(object.top) / 100 + xy - stageHeight / 2) * factor
      assert.ok(projectedX >= 0 && projectedX <= stageWidth && projectedY >= 0 && projectedY <= stageHeight, `${width}px: ${projectedX},${projectedY}`)
    }
    for (const selector of ['.depth-vignette--calendar', '.depth-vignette--attendance']) {
      const card = style(sceneCss, selector, width)
      assert.equal(card.top, 'auto'); assert.ok(parseFloat(card.bottom) >= 12)
      assert.doesNotMatch(card.transform, /translateZ|perspective/)
      assert.ok(length(card.width, width) * 2 + 16 < stageWidth)
    }
  }
})
test('desktop layout and motion retain the existing two-column composition', () => {
  for (const width of [768, 1024, 1440]) {
    assert.notEqual(style(globalCss, prefix + '.hero', width).display, 'flex')
    const card = style(sceneCss, '.depth-vignette--calendar', width)
    assert.match(card.transform, /translateZ\(46px\)/)
  }
  assert.deepEqual(compileTemplate({ source: scene.template.content, id: 'mobile-scene', filename: 'LandingDepthScene.vue' }).errors, [])
  assert.deepEqual(compileStyle({ source: scene.styles[0].content, id: 'mobile-scene', filename: 'LandingDepthScene.vue', scoped: true }).errors, [])
})
