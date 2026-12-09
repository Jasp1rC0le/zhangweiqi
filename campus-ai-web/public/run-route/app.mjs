import {
  parsePlan,
  oval,
  point,
  readPoint,
  project,
  courseFrom,
  sample,
  makeGPX,
  readGPX,
  coordinatesFromText,
} from './course.mjs'

const $ = (id) => document.getElementById(id)
const dialog = $('settings'),
  form = $('settings-form'),
  canvas = $('map'),
  ctx = canvas.getContext('2d')
let config = { mode: 'oval', center: null, axis: 90, text: '', file: null, part: 0 }
let course = courseFrom(oval(point(0, 0), config.axis))
let drawing,
  pendingFile = null,
  pendingExport = false,
  generation = 0,
  locating = 0
let fileURL = '',
  frame = 0,
  seconds = 0,
  since = null
function clockText(t) {
  const n = Math.floor(t)
  const parts =
    n >= 3600
      ? [Math.floor(n / 3600), Math.floor(n / 60) % 60, n % 60]
      : [Math.floor(n / 60), n % 60]
  return parts.map((x) => String(x).padStart(2, '0')).join(':')
}
const kmText = (metres) =>
  new Intl.NumberFormat('en-US', {
    useGrouping: false,
    minimumFractionDigits: 2,
    maximumFractionDigits: 3,
  }).format(metres / 1000)
const paceText = (p) => `${Math.floor(p / 60)}:${String(Math.round(p % 60)).padStart(2, '0')}`
const theme = matchMedia('(prefers-color-scheme: dark)')
function chartPalette() {
  const style = getComputedStyle(document.documentElement)
  return Object.fromEntries(
    ['grid', 'lane-edge', 'lane-fill', 'course', 'marker', 'label', 'surface'].map((k) => [
      k,
      style.getPropertyValue('--' + k).trim(),
    ]),
  )
}

function message(node, value, error = false) {
  node.textContent = value
  node.dataset.error = String(error)
}

// An opted-in phone can remember the launcher. This flag does not establish that
// an app is installed or that iOS actually accepted a location.
const launcherPreference = 'campthink.run.showNativeLauncher'
function syncLauncher() {
  const optedIn = location.hash === '#native-runner'
  let show = optedIn
  try {
    if (optedIn) localStorage.setItem(launcherPreference, '1')
    show ||= localStorage.getItem(launcherPreference) === '1'
  } catch {
    /* The explicit fragment also works without browser storage. */
  }
  renderLauncher(show)
}
function renderLauncher(show) {
  $('native-runner').hidden = !show
  $('draw-native').className = show ? 'primary' : 'secondary'
  $('web-draw').className = show ? 'secondary' : 'primary'
  $('web-draw-label').textContent = show ? '网页画圈' : '开始模拟'
  $('native-draw-label').textContent = show ? '开始模拟' : '打开运动端'
  $('draw-hint').textContent = show
    ? '开始模拟会打开 iPhone 运动端，在地图上画圈即可。'
    : '网页可画圈预览。设备定位需在已安装的 iPhone 运动端启动。'
}
$('start-native').addEventListener('click', () => {
  message($('native-status'), '请在运动端查看设备会话状态。')
})
$('forget-native').addEventListener('click', () => {
  try {
    localStorage.removeItem(launcherPreference)
  } catch {
    /* The current tab can still hide it. */
  }
  if (location.hash === '#native-runner')
    history.replaceState(null, '', location.pathname + location.search)
  renderLauncher(false)
  message($('native-status'), '')
  $('play').focus()
})
window.addEventListener('hashchange', syncLauncher)
syncLauncher()
$('draw-native').addEventListener('click', () => {
  message($('draw-hint'), '已请求打开 iPhone 运动端。若未打开，请确认已安装；网页画圈可独立使用。')
})
let openingMap = false
$('web-draw').addEventListener('click', async () => {
  if (openingMap) return
  openingMap = true
  try {
    const { openDrawing } = await import('./draw-map.mjs')
    await openDrawing({
      center: config.mode === 'custom' ? course.segments[0].a : config.center,
      plan: course.plan,
      onFinish: (loop, plan) => {
        const drawn = courseFrom(loop, plan)
        config = {
          mode: 'custom',
          center: config.center,
          axis: config.axis,
          text: loop.map((p) => p.lat + ',' + p.lon).join('\n'),
          file: null,
          part: 0,
        }
        course = drawn
        seconds = 0
        since = Date.now()
        clearExport()
        $('route-title').textContent = '手绘路线'
        $('route-kind').textContent = '闭合循环'
        $('position').textContent = `已画好一圈，单圈 ${course.sourceMetres.toFixed(1)} 米。`
        updateMetrics()
        prepareDrawing()
        updateClock()
      },
      onAlternate: () => {
        openSettings()
        form.elements.mode.value = 'custom'
        showFields()
        $('points').focus()
      },
    })
  } catch (error) {
    message($('draw-hint'), error.message || '地图暂时无法打开。', true)
  } finally {
    openingMap = false
  }
})
function updateMetrics() {
  const { metres, pace, duration, speed } = course.plan
  $('goal-km').textContent = kmText(metres)
  $('progress-km').textContent = kmText(metres)
  $('goal-pace').textContent = paceText(pace).replace(':', '′') + '″'
  $('goal-time').textContent = clockText(duration).replace(/^0(?=\d:)/, '')
  $('end-time').textContent = clockText(duration)
  $('scrub').max = String(duration)
  $('help-speed').textContent = `${Number((speed * 3.6).toFixed(3))} 公里/小时`
}

function prepareDrawing() {
  const rect = canvas.getBoundingClientRect()
  if (rect.width <= 0 || rect.height <= 0) return
  const dpr = Math.min(3, window.devicePixelRatio || 1)
  canvas.width = Math.round(rect.width * dpr)
  canvas.height = Math.round(rect.height * dpr)
  ctx.setTransform(canvas.width / rect.width, 0, 0, canvas.height / rect.height, 0, 0)
  const anchor = course.segments[0].a
  const projected = [project(anchor, anchor), ...course.segments.map((s) => project(anchor, s.b))]
  let xMin = Infinity,
    xMax = -Infinity,
    yMin = Infinity,
    yMax = -Infinity
  for (const p of projected) {
    xMin = Math.min(xMin, p.x)
    xMax = Math.max(xMax, p.x)
    yMin = Math.min(yMin, p.y)
    yMax = Math.max(yMax, p.y)
  }
  const k = Math.min(
    (rect.width - 92) / Math.max(1, xMax - xMin),
    (rect.height - 74) / Math.max(1, yMax - yMin),
  )
  const pts = projected.map((p) => ({
    x: rect.width / 2 + (p.x - (xMin + xMax) / 2) * k,
    y: rect.height / 2 - (p.y - (yMin + yMax) / 2) * k,
  }))
  const line = new Path2D()
  line.moveTo(pts[0].x, pts[0].y)
  for (const p of pts.slice(1)) line.lineTo(p.x, p.y)
  drawing = { pts, line, w: rect.width, h: rect.height, colors: chartPalette() }
  render()
}

function paint(s) {
  if (!drawing) return
  const { pts, line, w, h, colors } = drawing
  ctx.clearRect(0, 0, w, h)
  ctx.beginPath()
  const grid = 24
  for (let x = (w / 2) % grid; x < w; x += grid) {
    ctx.moveTo(x, 12)
    ctx.lineTo(x, h - 12)
  }
  for (let y = (h / 2) % grid; y < h - 12; y += grid) {
    ctx.moveTo(15, y)
    ctx.lineTo(w - 15, y)
  }
  ctx.strokeStyle = colors.grid
  ctx.lineWidth = 0.75
  ctx.stroke()
  ctx.lineJoin = ctx.lineCap = 'round'
  if (config.mode === 'oval') {
    for (const [width, color] of [
      [20, colors['lane-edge']],
      [18, colors['lane-fill']],
      [12, colors['lane-edge']],
      [10, colors['lane-fill']],
      [6, colors['lane-edge']],
      [4, colors['lane-fill']],
    ]) {
      ctx.strokeStyle = color
      ctx.lineWidth = width
      ctx.stroke(line)
    }
  } else {
    ctx.strokeStyle = colors['lane-fill']
    ctx.lineWidth = 8
    ctx.stroke(line)
  }
  ctx.strokeStyle = colors.course
  ctx.lineWidth = 2.4
  ctx.stroke(line)
  const a = pts[s.legIndex],
    b = pts[s.legIndex + 1],
    leg = course.segments[s.legIndex]
  const f = Math.min(1, Math.max(0, (s.distance - leg.start) / leg.d))
  const x = a.x + (b.x - a.x) * f,
    y = a.y + (b.y - a.y) * f
  ctx.fillStyle = colors.label
  ctx.font = '12px system-ui'
  ctx.textAlign = 'left'
  const start = pts[0],
    finish = pts.at(-1)
  const together = Math.hypot(finish.x - start.x, finish.y - start.y) < 10
  const label = (p, text) =>
    ctx.fillText(
      text,
      Math.max(14, Math.min(w - 50, p.x + 8)),
      Math.max(20, Math.min(h - 12, p.y + 24)),
    )
  label(start, together ? '起 / 终' : '起点')
  if (!together) label(finish, '终点')
  ctx.beginPath()
  ctx.arc(x, y, 12, 0, Math.PI * 2)
  ctx.fillStyle = 'rgba(246,139,57,0.22)'
  ctx.fill()
  ctx.beginPath()
  ctx.arc(x, y, 6, 0, Math.PI * 2)
  ctx.fillStyle = colors.marker
  ctx.fill()
  ctx.lineWidth = 2
  ctx.strokeStyle = colors.surface
  ctx.stroke()
  ctx.fillStyle = colors.label
  ctx.font = '11px system-ui'
  ctx.fillText('N', w - 30, 26)
  ctx.beginPath()
  ctx.moveTo(w - 26, 34)
  ctx.lineTo(w - 29, 42)
  ctx.lineTo(w - 23, 42)
  ctx.closePath()
  ctx.fill()
}

function playTime() {
  const delta = since === null ? 0 : Math.max(0, Date.now() - since) / 1000
  return Math.min(course.plan.duration, seconds + delta)
}

function render() {
  let t = playTime()
  const duration = course.plan.duration
  if (t >= duration) {
    since = null
    seconds = duration
    t = duration
  }
  const s = sample(course, t)
  paint(s)
  $('elapsed').textContent = clockText(t)
  $('covered').textContent = (s.distance / 1000).toFixed(2)
  $('scrub').value = String(t)
  $('scrub').setAttribute('aria-valuetext', clockText(t))
  const running = since !== null
  const status = running ? '预览中' : t === duration ? '已完成' : t > 0 ? '已暂停' : '待开始'
  if ($('state-text').textContent !== status) $('state-text').textContent = status
  $('play').dataset.playing = String(running)
  $('play-label').textContent = running
    ? '暂停预览'
    : t === duration
      ? '重新预览'
      : t > 0
        ? '继续预览'
        : '开始预览'
  $('reset').disabled = !running && t === 0
}

function tick() {
  frame = 0
  render()
  if (since !== null && !document.hidden) frame = requestAnimationFrame(tick)
}

function updateClock() {
  cancelAnimationFrame(frame)
  tick()
}

$('play').addEventListener('click', () => {
  if (since !== null) {
    seconds = playTime()
    since = null
  } else {
    if (seconds >= course.plan.duration) seconds = 0
    since = Date.now()
  }
  updateClock()
})
$('reset').addEventListener('click', () => {
  seconds = 0
  since = null
  updateClock()
})
$('scrub').addEventListener('input', (e) => {
  seconds = Number(e.target.value)
  since = null
  updateClock()
})
document.addEventListener('visibilitychange', updateClock)
new ResizeObserver(prepareDrawing).observe(canvas.parentElement)

const mode = () => form.elements.mode.value
function showFields() {
  $('oval-fields').hidden = mode() !== 'oval'
  $('custom-fields').hidden = mode() !== 'custom'
}
function angleText() {
  const angle = Number($('heading').value)
  const suffix =
    { 0: ' · 南北', 45: ' · 东北—西南', 90: ' · 东西', 135: ' · 西北—东南' }[angle] || ''
  $('angle').textContent = angle + '°' + suffix
}
function fileFields(selected = 0) {
  $('file-name').textContent = pendingFile ? pendingFile.name : ''
  $('part-field').hidden = !pendingFile || pendingFile.parts.length < 2
  $('part').replaceChildren(
    ...(pendingFile?.parts || []).map(
      (points, i) => new Option(`第 ${i + 1} 段 · ${points.length} 个点`, String(i)),
    ),
  )
  if (pendingFile) $('part').value = String(selected)
}
function openSettings(forExport = false) {
  pendingExport = forExport
  generation++
  locating++
  form.elements.mode.value = config.mode
  $('setting-km').value = String(course.plan.metres / 1000)
  $('setting-pace').value = paceText(course.plan.pace)
  $('center').value = config.center ? `${config.center.lat}, ${config.center.lon}` : ''
  $('heading').value = String(config.axis)
  $('points').value = config.text
  $('gpx-file').value = ''
  pendingFile = config.file
  $('apply').disabled = false
  $('locate').disabled = false
  $('apply').textContent = forExport ? '应用并导出' : '应用路线'
  fileFields(config.part)
  showFields()
  angleText()
  message(
    $('form-msg'),
    forExport ? '导出需要地理位置。请设置跑道中心，或选择「自定义线路」。' : '',
  )
  dialog.showModal()
}
$('edit').addEventListener('click', () => openSettings())
$('edit-place').addEventListener('click', () => openSettings())
$('dismiss').addEventListener('click', () => dialog.close())
dialog.addEventListener('close', () => {
  generation++
  locating++
  pendingExport = false
})
form.querySelectorAll('[name=mode]').forEach((el) =>
  el.addEventListener('change', () => {
    generation++
    locating++
    $('apply').disabled = false
    $('locate').disabled = false
    showFields()
    message($('form-msg'), '')
  }),
)
$('heading').addEventListener('input', angleText)
$('center').addEventListener('input', () => {
  locating++
  $('locate').disabled = false
})
$('points').addEventListener('input', () => {
  generation++
  pendingFile = null
  $('gpx-file').value = ''
  fileFields()
  $('apply').disabled = false
})
$('locate').addEventListener('click', () => {
  if (!navigator.geolocation) {
    message($('form-msg'), '当前浏览器没有提供定位。可手动输入中心坐标。', true)
    return
  }
  const request = ++locating
  $('locate').disabled = true
  message($('form-msg'), '正在获取本机位置…')
  navigator.geolocation.getCurrentPosition(
    (pos) => {
      if (request !== locating || !dialog.open || mode() !== 'oval') return
      $('locate').disabled = false
      $('center').value = `${pos.coords.latitude.toFixed(7)}, ${pos.coords.longitude.toFixed(7)}`
      message(
        $('form-msg'),
        `已填入当前位置，设备估计精度约 ${Math.round(pos.coords.accuracy)} 米。可手动调整。`,
      )
    },
    () => {
      if (request !== locating || !dialog.open) return
      $('locate').disabled = false
      message(
        $('form-msg'),
        '暂时无法读取位置。可检查浏览器定位权限，或直接粘贴跑道中心坐标。',
        true,
      )
    },
    { enableHighAccuracy: true, maximumAge: 0, timeout: 15000 },
  )
})
$('gpx-file').addEventListener('change', async (e) => {
  const file = e.target.files[0]
  if (!file) return
  const request = ++generation
  pendingFile = null
  fileFields()
  $('apply').disabled = true
  message($('form-msg'), '正在读取 GPX…')
  try {
    if (file.size > 8 * 1024 * 1024) throw new Error('文件超过 8 MB，请导出所需的轨迹段再导入。')
    const parts = readGPX(await file.text())
    if (request !== generation || !dialog.open) return
    pendingFile = { name: file.name, parts }
    $('points').value = ''
    fileFields()
    message(
      $('form-msg'),
      parts.length > 1 ? '文件内含多段路线，请选择要使用的连续段。' : '已读取路线，可应用预览。',
    )
  } catch (error) {
    if (request === generation) message($('form-msg'), error.message, true)
  } finally {
    if (request === generation) $('apply').disabled = false
  }
})
function clearExport() {
  if (fileURL) URL.revokeObjectURL(fileURL)
  fileURL = ''
  $('export-status').replaceChildren()
}
form.addEventListener('submit', (e) => {
  e.preventDefault()
  try {
    const kind = mode(),
      axis = Number($('heading').value),
      rawCenter = $('center').value.trim()
    const center = kind === 'oval' && rawCenter ? readPoint(rawCenter) : config.center
    if (kind === 'oval' && !rawCenter && pendingExport)
      throw new Error('请输入跑道中心坐标，或点「用当前位置作跑道中心」。')
    const selected = kind === 'oval' ? (rawCenter ? center : null) : center
    const text = $('points').value.trim(),
      part = Number($('part').value) || 0
    const pts =
      kind === 'oval'
        ? oval(selected || point(0, 0), axis)
        : pendingFile
          ? pendingFile.parts[part]
          : coordinatesFromText(text)
    const next = courseFrom(pts, parsePlan($('setting-km').value, $('setting-pace').value))
    config = { mode: kind, center: selected, axis, text, file: pendingFile, part }
    course = next
    seconds = 0
    since = null
    cancelAnimationFrame(frame)
    clearExport()
    const isOval = kind === 'oval'
    $('route-title').textContent = isOval ? '400 米跑道' : '自定义线路'
    $('route-kind').textContent = isOval
      ? `${Number((course.plan.metres / 400).toFixed(3))} 圈`
      : course.sourceMetres >= course.plan.metres
        ? `截取前 ${Number((course.plan.metres / 1000).toFixed(3))} 公里`
        : course.closed
          ? '闭合循环'
          : '原路折返'
    $('position').textContent = isOval
      ? selected
        ? `跑道中心 ${selected.lat.toFixed(6)}, ${selected.lon.toFixed(6)}，长轴 ${axis}°。`
        : '预览使用跑道示意。可以直接在地图上画一圈。'
      : `${pendingFile ? `${pendingFile.name} · 第 ${part + 1} 段` : '已使用输入的坐标'}，原路线 ${course.sourceMetres.toFixed(1)} 米。`
    $('edit-place').textContent = '调整路线位置'
    const exportNow = pendingExport
    dialog.close()
    updateMetrics()
    prepareDrawing()
    if (exportNow) exportCourse()
  } catch (error) {
    message($('form-msg'), error.message, true)
  }
})

function downloadLink(file) {
  const a = document.createElement('a')
  a.href = fileURL
  a.download = file.name
  a.textContent = '保存 GPX 文件'
  return a
}
async function exportCourse() {
  if (config.mode === 'oval' && !config.center) {
    openSettings(true)
    return
  }
  clearExport()
  let file
  try {
    file = new File(
      [makeGPX(course)],
      `匀速路线-${Number(course.plan.metres.toFixed(2))}m-${Number((course.plan.duration / 60).toFixed(3))}min.gpx`,
      { type: 'application/gpx+xml' },
    )
  } catch (error) {
    message($('export-status'), error.message, true)
    return
  }
  fileURL = URL.createObjectURL(file)
  const token = fileURL
  const fallback = downloadLink(file),
    status = $('export-status')
  const hint = `文件已包含完整路线和配速（${Number((course.plan.speed * 3.6).toFixed(3))} 公里/小时），可在 Campthink 运动中导入。`
  status.append(fallback, '。' + hint)
  if (navigator.canShare?.({ files: [file] }) && navigator.share) {
    try {
      await navigator.share({ files: [file], title: `${kmText(course.plan.metres)} 公里匀速路线` })
    } catch (error) {
      if (token !== fileURL) return
      if (error.name !== 'AbortError')
        status.replaceChildren('可手动下载：', downloadLink(file), '。' + hint)
    }
  } else fallback.click()
}
$('export').addEventListener('click', exportCourse)
window.addEventListener('pagehide', (e) => {
  if (!e.persisted) clearExport()
})
theme.addEventListener('change', () => {
  requestAnimationFrame(() => {
    if (drawing) drawing.colors = chartPalette()
    render()
  })
})
updateMetrics()
prepareDrawing()
