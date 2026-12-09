import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

test('production policy scopes location to check-in and route documents and camera to classroom check-in', { timeout: 1500 }, async () => {
  const source = await readFile(new URL('./Caddyfile.example', import.meta.url), 'utf8')
  assert.match(source, /^\s*@check_in_geo path \/class-check-in \/class-check-in\/$/m)
  assert.match(source, /^\s*@night_roll_call_geo path \/zhongde-attendance\/night-roll-call \/zhongde-attendance\/night-roll-call\/ \/night-roll-call \/night-roll-call\/$/m)
  assert.match(source, /^\s*@run_route_geo path \/run-route \/run-route\/ \/run-route\/index\.html$/m)
  assert.match(source, /^\s*@no_check_in_geo not path \/class-check-in \/class-check-in\/ \/zhongde-attendance\/night-roll-call \/zhongde-attendance\/night-roll-call\/ \/night-roll-call \/night-roll-call\/ \/run-route \/run-route\/ \/run-route\/index\.html$/m)
  assert.match(source, /^\s*@app_page path_regexp .*\|night-roll-call\|/m)
  const headers = [...source.matchAll(/^\s*header (@\w+) Permissions-Policy "([^"]+)"/gm)]
  assert.deepEqual(Object.fromEntries(headers.map(([, matcher, value]) => [matcher, value])), {
    '@check_in_geo': 'camera=(self), microphone=(self), geolocation=(self)',
    '@night_roll_call_geo': 'camera=(), microphone=(self), geolocation=(self)',
    '@run_route_geo': 'camera=(), microphone=(), geolocation=(self)',
    '@no_check_in_geo': 'camera=(), microphone=(self), geolocation=()',
  })
  const component = await readFile(new URL('../campus-ai-web/src/components/HoldToTalk.vue', import.meta.url), 'utf8')
  assert.match(component, /policy\.allowsFeature\('microphone'\)/)
  const ownerGuard = component.match(/^\s*owner:\s*\(\)\s*=>\s*([^?\n]+)\?\s*props\.scope\s*:\s*'',?\s*$/m)?.[1]
  assert.ok(ownerGuard,'voice capture must deny ownership when its guard fails')
  assert.deepEqual(ownerGuard.split('&&').map(term=>term.trim()).sort(),['!props.disabled','consent.value','enabled.value'])
})

test('only the route document can display OSM tiles, and it cannot execute third-party scripts', async () => {
  const config = await readFile(new URL('./Caddyfile.example', import.meta.url), 'utf8')
  const csp = Object.fromEntries([...config.matchAll(/^\s*header (@\w+) Content-Security-Policy "([^"]+)"/gm)]
    .map(([, key, value]) => [key, value]))
  assert.match(config, /^\s*@non_route_doc not path \/run-route \/run-route\/ \/run-route\/index\.html$/m)
  assert.match(csp['@run_route_geo'], /img-src 'self' data: blob: https:\/\/tile\.openstreetmap\.org;/)
  assert.equal(csp['@run_route_geo'].replace(' https://tile.openstreetmap.org',''), csp['@non_route_doc'])
  assert.match(csp['@run_route_geo'], /script-src 'self';/)
})
