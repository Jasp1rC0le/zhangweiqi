import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { ElButton, ElForm, ElFormItem, ElIcon, ElInput, ElOption, ElSelect } from 'element-plus'
import 'element-plus/es/components/base/style/css'
import 'element-plus/es/components/button/style/css'
import 'element-plus/es/components/dialog/style/css'
import 'element-plus/es/components/dropdown/style/css'
import 'element-plus/es/components/form/style/css'
import 'element-plus/es/components/form-item/style/css'
import 'element-plus/es/components/icon/style/css'
import 'element-plus/es/components/input/style/css'
import 'element-plus/es/components/message/style/css'
import 'element-plus/es/components/message-box/style/css'
import 'element-plus/es/components/option/style/css'
import 'element-plus/es/components/select/style/css'

import App from './App.vue'
import router from './router'
import { installControlMotion } from './utils/controlMotion'
import { installTactileFeedback } from './utils/tactileFeedback'
import { installThemeMode } from './utils/themeMode'
import SelectField from './components/SelectField.vue'
import DateField from './components/DateField.vue'
import TimeField from './components/TimeField.vue'
import DateTimeField from './components/DateTimeField.vue'
import './styles/campthink.css'
import './styles/readability.css'
import './styles/confirmation.css'
import './styles/public-refinement.css'
import './styles/site-depth.css'

const app = createApp(App)

app.use(createPinia())
app.use(router)

for (const component of [ElButton, ElForm, ElFormItem, ElIcon, ElInput, ElOption, ElSelect]) {
  app.component(component.name, component)
}
for (const [name, component] of Object.entries({ SelectField, DateField, TimeField, DateTimeField })) app.component(name, component)

const disposeThemeMode = installThemeMode()

function mount() {
  app.mount('#app')
  window.dispatchEvent(new Event('campthink:mounted'))
  const disposeControlMotion = installControlMotion(document)
  const disposeTactileFeedback = installTactileFeedback(document)
  if (import.meta.hot) import.meta.hot.dispose(() => { disposeControlMotion(); disposeTactileFeedback(); disposeThemeMode() })
}

// Keep the opening frame while the first route resolves. Route failures mount the recovery view.
void router.isReady().then(mount, mount)

import "./styles/zhongde-cinema.css"

import "./styles/campus-cinema.css"
import './styles/cinema-controls.css'
import './styles/surface-lighting.css'

import './styles/attendance-material.css'

import './styles/control-motion.css'

import './styles/warm-unified.css'
import './styles/page-palettes.css'

import './styles/tactile-feedback.css'
import './styles/squircle.css'
import './styles/campthink-system.css'
import './styles/theme-modes.css'
