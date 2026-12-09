import geodesic from './vendor/geographiclib-geodesic.mjs'

const earth = geodesic.Geodesic.WGS84
export const METRES = 1600
export const SECONDS = 480
export const SPEED = METRES / SECONDS
const RAD = Math.PI / 180
const EPS = 0.000001

export function runPlan(metres = METRES, pace = 300) {
  if (!Number.isFinite(metres) || metres < 1 || metres > 100_000)
    throw new Error('目标距离须在 1 米至 100 公里之间。')
  if (!Number.isFinite(pace) || pace < 1 || pace > 3600)
    throw new Error('配速请填写每公里 0:01 至 60:00 之间的时间。')
  const speed = 1000 / pace,
    duration = metres / speed
  if (duration < 1 || duration > 86400) throw new Error('本次用时须在 1 秒至 24 小时之间。')
  return { metres, pace, speed, duration }
}

export function parsePlan(kmText, paceText) {
  const km = String(kmText).trim().replace(/[，,]/g, '.')
  const p = String(paceText).trim().replace('：', ':')
  const parts = /^(\d{1,2})(?::([0-5]\d))?$/.exec(p)
  if (!/^(?:\d+(?:\.\d+)?|\.\d+)$/.test(km) || !parts)
    throw new Error('填入公里数和每公里用时，例如 1.6 公里、5:00。')
  return runPlan(Number(km) * 1000, Number(parts[1]) * 60 + Number(parts[2] || 0))
}

export function closeStroke(points) {
  const loop = []
  for (const raw of points) {
    const p = point(raw.lat, raw.lon)
    if (!loop.length || inverse(loop.at(-1), p).s12 >= 0.5) loop.push(p)
  }
  if (loop.length > 1 && inverse(loop[0], loop.at(-1)).s12 < 0.5) loop.pop()
  if (loop.length < 3 || loop.length > 8192) throw new Error('请用一笔画出一个圈。')
  const xy = loop.map((p) => project(loop[0], p))
  const area = xy.reduce((sum, a, i) => {
    const b = xy[(i + 1) % xy.length]
    return sum + a.x * b.y - b.x * a.y
  }, 0)
  if (Math.abs(area) < 2) throw new Error('请画一个有宽度的圈。')
  return [...loop, loop[0]]
}

export function point(lat, lon) {
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
    throw new Error('纬度须在 −90 到 90 之间，经度须在 −180 到 180 之间。')
  }
  return { lat, lon }
}

export function readPoint(text) {
  const number = '[+-]?(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)'
  const match = text.trim().match(new RegExp('^(' + number + ')\\s*[,，]\\s*(' + number + ')$'))
  if (!match) throw new Error('请按「纬度, 经度」输入一组 GPS 坐标。')
  return point(Number(match[1]), Number(match[2]))
}

function inverse(a, b) {
  return earth.Inverse(a.lat, a.lon, b.lat, b.lon)
}

function move(start, heading, metres) {
  const p = earth.Direct(start.lat, start.lon, heading, metres)
  return { lat: p.lat2, lon: p.lon2 }
}

export function project(origin, p) {
  const line = inverse(origin, p)
  const a = line.azi1 * RAD
  return { x: line.s12 * Math.sin(a), y: line.s12 * Math.cos(a) }
}

// Two straights and two polygonal semicircles. Size the chords, since a GPX reader
// joins the exported vertices with straight geodesic segments.
export function oval(center, axis) {
  if (!Number.isFinite(axis)) throw new Error('请输入有效的跑道方向。')
  const straight = 84.39
  const halfTurns = 24
  const radius = (400 - 2 * straight) / (4 * halfTurns * Math.sin(Math.PI / (2 * halfTurns)))
  const xy = [
    [radius, -straight / 2],
    [radius, straight / 2],
  ]
  for (let i = 1; i <= halfTurns; i++) {
    const angle = (Math.PI * i) / halfTurns
    xy.push([radius * Math.cos(angle), straight / 2 + radius * Math.sin(angle)])
  }
  xy.push([-radius, -straight / 2])
  for (let i = 1; i < halfTurns; i++) {
    const angle = Math.PI + (Math.PI * i) / halfTurns
    xy.push([radius * Math.cos(angle), -straight / 2 + radius * Math.sin(angle)])
  }
  function placed(scale) {
    const pts = xy.map(([x, y]) =>
      move(center, axis + Math.atan2(x, y) / RAD, scale * Math.hypot(x, y)),
    )
    return [...pts, pts[0]]
  }
  const first = placed(1)
  const measured = first.slice(1).reduce((sum, p, i) => sum + inverse(first[i], p).s12, 0)
  return placed(400 / measured)
}

export function courseFrom(source, requested = runPlan()) {
  const plan = runPlan(requested.metres, requested.pace)
  const vertices = []
  for (const raw of source) {
    const p = point(raw.lat, raw.lon)
    if (!vertices.length || inverse(vertices.at(-1), p).s12 >= 0.05) vertices.push(p)
  }
  if (vertices.length < 2) throw new Error('请至少提供两个不同的路线点。')
  const closed = vertices.length > 2 && inverse(vertices[0], vertices.at(-1)).s12 <= 0.5
  if (closed) vertices[vertices.length - 1] = vertices[0]
  const forward = []
  let sourceMetres = 0
  for (let i = 1; i < vertices.length; i++) {
    const a = vertices[i - 1],
      b = vertices[i]
    const v = inverse(a, b)
    if (v.s12 < 0.05) continue
    forward.push({ a, b, d: v.s12, heading: v.azi1, reverseHeading: v.azi2 + 180 })
    sourceMetres += v.s12
  }
  if (sourceMetres < 1) throw new Error('路线长度不足 1 米，请选择相距更远的点。')
  const segments = []
  let end = 0
  let reversing = false
  while (end < plan.metres - EPS) {
    for (let i = 0; i < forward.length && end < plan.metres - EPS; i++) {
      const leg = forward[reversing ? forward.length - 1 - i : i]
      const a = reversing ? leg.b : leg.a
      const heading = reversing ? leg.reverseHeading : leg.heading
      const remaining = plan.metres - end
      const reachesTarget = leg.d >= remaining - EPS
      const d = reachesTarget ? remaining : leg.d
      const b = d < leg.d - EPS ? move(a, heading, d) : reversing ? leg.a : leg.b
      if (segments.length >= 65_536) throw new Error('路线点数过多，请扩大圈或缩短距离。')
      segments.push({ a, b, d, heading, start: end, end: reachesTarget ? plan.metres : end + d })
      end = segments.at(-1).end
    }
    if (!closed) reversing = !reversing
  }
  return { segments, sourceMetres, closed, plan }
}

export function sample(course, seconds) {
  const time = Math.min(course.plan.duration, Math.max(0, seconds))
  const distance = time === course.plan.duration ? course.plan.metres : time * course.plan.speed
  const legs = course.segments
  let left = 0,
    right = legs.length - 1
  while (left < right) {
    const mid = Math.floor((left + right) / 2)
    if (legs[mid].end <= distance) left = mid + 1
    else right = mid
  }
  const leg = legs[left]
  const pos =
    distance <= leg.start
      ? leg.a
      : distance >= leg.end
        ? leg.b
        : move(leg.a, leg.heading, distance - leg.start)
  return { ...pos, time, distance, legIndex: left }
}

export function makeGPX(course, start = new Date()) {
  const originTime = start.getTime()
  if (!Number.isFinite(originTime)) throw new Error('导出的起始时间无效。')
  const rows = [
    '<?xml version="1.0" encoding="UTF-8"?>',
    '<gpx version="1.1" creator="Campthink" xmlns="http://www.topografix.com/GPX/1/1" xmlns:ct="https://campthink.cn/schema/run/1">',
    `<trk><name>Campthink 匀速模拟路线</name><extensions><ct:plan metres="${course.plan.metres}" secondsPerKM="${course.plan.pace}"/></extensions><trkseg>`,
  ]
  let previousTime = -1
  function append(p, distance) {
    const ms = Math.round((distance / course.plan.speed) * 1000)
    const t = new Date(originTime + ms).toISOString()
    const row = `<trkpt lat="${p.lat.toFixed(9)}" lon="${p.lon.toFixed(9)}"><time>${t}</time></trkpt>`
    if (ms === previousTime) rows[rows.length - 1] = row
    else rows.push(row)
    previousTime = ms
  }
  append(course.segments[0].a, 0)
  for (const leg of course.segments) {
    // Keep every corner and turnaround. Uniform time sampling across a corner
    // would cause importing apps to cut it and measure a shorter route.
    const count = Math.max(1, Math.ceil(leg.d / (2 * course.plan.speed)))
    if (rows.length - 3 + count > 65_536)
      throw new Error('本次 GPX 路点过多，请缩短目标距离或简化路线。')
    for (let i = 1; i <= count; i++) {
      const d = (leg.d * i) / count
      append(
        i === count ? leg.b : move(leg.a, leg.heading, d),
        i === count ? leg.end : leg.start + d,
      )
    }
  }
  rows.push('</trkseg></trk></gpx>')
  return rows.join('\n')
}

export function coordinatesFromText(text) {
  return text
    .split(/\r\n?|\n/)
    .filter((row) => row.trim())
    .map((row, i) => {
      try {
        return readPoint(row)
      } catch (error) {
        throw new Error(`第 ${i + 1} 个坐标有误。${error.message}`, { cause: error })
      }
    })
}

export function readGPX(xmlText) {
  const xml = new DOMParser().parseFromString(xmlText, 'application/xml')
  if (xml.documentElement.localName !== 'gpx' || xml.getElementsByTagName('parsererror').length) {
    throw new Error('文件不是有效的 GPX，请重新选择。')
  }
  const root = xml.documentElement
  const children = (node, type) => Array.from(node.children).filter((c) => c.localName === type)
  const points = (node, type) =>
    children(node, type).map((n) => {
      const lat = n.getAttribute('lat'),
        lon = n.getAttribute('lon')
      if (!lat?.trim() || !lon?.trim()) throw new Error('GPX 中有点缺少经纬度。')
      return point(Number(lat), Number(lon))
    })
  const parts = []
  for (const track of children(root, 'trk')) {
    for (const seg of children(track, 'trkseg')) {
      const pts = points(seg, 'trkpt')
      if (pts.length >= 2) parts.push(pts)
    }
  }
  for (const route of children(root, 'rte')) {
    const pts = points(route, 'rtept')
    if (pts.length >= 2) parts.push(pts)
  }
  if (!parts.length) {
    const pts = points(root, 'wpt')
    if (pts.length >= 2) parts.push(pts)
  }
  if (!parts.length) throw new Error('GPX 里没有含两个点的连续路线。')
  return parts
}
