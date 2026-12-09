import * as L from './vendor/leaflet/leaflet.mjs'
import { closeStroke, parsePlan, point } from './course.mjs'

let css
function loadStyle() {
  if (!css)
    css = new Promise((resolve, reject) => {
      const el = document.createElement('link')
      el.rel = 'stylesheet'
      el.href = new URL('./vendor/leaflet/leaflet.css', import.meta.url).href
      el.onload = resolve
      el.onerror = () => {
        css = null
        el.remove()
        reject(new Error('地图样式加载失败，请重试。'))
      }
      document.head.append(el)
    })
  return css
}

export async function openDrawing({ center, plan, onFinish, onAlternate }) {
  const by = (id) => document.getElementById(id)
  const dialog = by('draw-dialog')
  if (dialog.open) return
  dialog.showModal()
  const controller = new AbortController()
  const { signal } = controller
  const note = (text, err = false) => {
    by('draw-msg').textContent = text
    by('draw-msg').dataset.error = String(err)
  }
  let map,
    ink,
    pointerId,
    lastPixel,
    points = [],
    moving = !center,
    located = false,
    locationTicket = 0
  let positionPin
  let hasTiles = false,
    tileError = false
  const surface = by('draw-surface'),
    wrap = surface.parentElement
  const on = (el, name, handler) => el.addEventListener(name, handler, { signal })
  const hide = () => dialog.close()
  const cancelStroke = () => {
    pointerId = null
    lastPixel = null
    points = []
    ink?.setLatLngs([])
  }
  const controls = () => {
    surface.style.pointerEvents = moving ? 'none' : 'auto'
    by('switch-map').textContent = moving ? '画路线' : '移动地图'
    if (map) {
      if (moving) map.dragging.enable()
      else map.dragging.disable()
    }
    note(
      moving
        ? '拖动、缩放地图找到场地，再切回「画路线」。'
        : '用手指画一圈，松手后自动闭合并在网页回放。',
    )
  }
  on(dialog, 'close', () => {
    locationTicket++
    controller.abort()
    if (surface.parentElement !== wrap) wrap.append(surface)
    if (map) map.remove()
  })
  on(by('close-draw'), 'click', hide)
  on(by('draw-alternate'), 'click', () => {
    hide()
    onAlternate()
  })
  by('draw-km').value = String(plan.metres / 1000)
  by('draw-pace').value =
    `${Math.floor(plan.pace / 60)}:${String(Math.round(plan.pace % 60)).padStart(2, '0')}`
  by('draw-locate').disabled = false
  note('正在载入地图…')
  try {
    await loadStyle()
  } catch (error) {
    if (dialog.open) note(error.message, true)
    return
  }
  if (signal.aborted || !dialog.open) return
  map = L.map(by('draw-map'), {
    zoomControl: true,
    attributionControl: true,
    maxZoom: 19,
    minZoom: 2,
    worldCopyJump: true,
  })
  map.setView(center ? [center.lat, center.lon] : [34.5, 108], center ? 18 : 4)
  map.attributionControl.setPrefix(false)
  const tiles = L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
    attribution:
      '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">OpenStreetMap contributors</a>',
    maxZoom: 19,
    updateWhenIdle: true,
    keepBuffer: 0,
    referrerPolicy: 'strict-origin-when-cross-origin',
  })
  tiles.on('tileload', () => {
    hasTiles = true
    tileError = false
    by('draw-map').classList.remove('missing-tiles')
  })
  tiles.on('tileerror', () => {
    tileError = true
  })
  tiles.on('load', () => {
    if (tileError && !hasTiles) {
      by('draw-map').classList.add('missing-tiles')
      note(
        map.getZoom() >= 15
          ? '底图暂未载入，仍可按比例尺画圈。'
          : '底图暂未载入，可点「用当前位置」找到场地。',
      )
    }
  })
  map.on('zoomstart', () => {
    hasTiles = false
    tileError = false
  })
  tiles.addTo(map)
  ink = L.polyline([], { color: '#1477e3', weight: 4, opacity: 1, interactive: false }).addTo(map)
  by('draw-map').append(surface)
  L.control.scale({ imperial: false, maxWidth: 75 }).addTo(map)
  controls()
  requestAnimationFrame(() => {
    if (!signal.aborted) map.invalidateSize()
  })
  on(by('switch-map'), 'click', () => {
    locationTicket++
    by('draw-locate').disabled = false
    cancelStroke()
    moving = !moving
    controls()
  })
  const locate = () => {
    if (!navigator.geolocation) {
      note('此浏览器无法获取位置。可移动地图找到场地。', true)
      return
    }
    const ticket = ++locationTicket
    by('draw-locate').disabled = true
    note('正在定位到场地…')
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        if (signal.aborted || ticket !== locationTicket) return
        by('draw-locate').disabled = false
        located = true
        const here = [pos.coords.latitude, pos.coords.longitude]
        map.setView(here, 18, { animate: false })
        positionPin?.remove()
        positionPin = L.circleMarker(here, {
          radius: 5,
          color: '#fff',
          weight: 2,
          fillColor: '#1373df',
          fillOpacity: 1,
          interactive: false,
        }).addTo(map)
        cancelStroke()
        moving = false
        controls()
      },
      () => {
        if (signal.aborted || ticket !== locationTicket) return
        by('draw-locate').disabled = false
        note('可点地图放大，或拖动地图找到场地，再切到「画路线」。', true)
      },
      { enableHighAccuracy: true, timeout: 12000, maximumAge: 30000 },
    )
  }
  on(by('draw-locate'), 'click', locate)
  if (!center) locate()
  map.on('click', (e) => {
    if (moving && map.getZoom() < 15 && !located) {
      locationTicket++
      by('draw-locate').disabled = false
      map.setView(e.latlng, 17, { animate: false })
      moving = false
      controls()
    }
  })
  const add = (e, forced = false) => {
    const r = map.getContainer().getBoundingClientRect()
    const pos = L.point(
      Math.max(0, Math.min(r.width, e.clientX - r.left)),
      Math.max(0, Math.min(r.height, e.clientY - r.top)),
    )
    if (!forced && lastPixel && lastPixel.distanceTo(pos) < 3) return
    const value = map.wrapLatLng(map.containerPointToLatLng(pos))
    if (points.length >= 8192) return
    points.push(point(value.lat, value.lng))
    lastPixel = pos
    ink.addLatLng(map.containerPointToLatLng(pos))
  }
  on(surface, 'pointerdown', (e) => {
    if (moving || e.button !== 0 || pointerId != null || !e.isPrimary) return
    if (map.getZoom() < 15) {
      note('请先放大到场地，或点「用当前位置」后画圈。', true)
      return
    }
    try {
      parsePlan(by('draw-km').value, by('draw-pace').value)
    } catch (error) {
      note(error.message, true)
      return
    }
    cancelStroke()
    pointerId = e.pointerId
    surface.setPointerCapture(e.pointerId)
    add(e, true)
  })
  on(surface, 'pointermove', (e) => {
    if (e.pointerId === pointerId) add(e)
  })
  on(surface, 'pointercancel', cancelStroke)
  on(surface, 'lostpointercapture', (e) => {
    if (pointerId === e.pointerId) cancelStroke()
  })
  on(surface, 'pointerup', (e) => {
    if (pointerId !== e.pointerId) return
    add(e, true)
    pointerId = null
    try {
      const loop = closeStroke(points)
      const target = parsePlan(by('draw-km').value, by('draw-pace').value)
      onFinish(loop, target)
      hide()
    } catch (error) {
      note(error.message, true)
      cancelStroke()
    }
  })
}
