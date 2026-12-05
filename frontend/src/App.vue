<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { api } from './api.js'
import { store, loadCamera, refreshDiagnostics } from './store.js'
import ControlTab from './components/ControlTab.vue'
import CameraTab from './components/CameraTab.vue'
import VlaTab from './components/VlaTab.vue'
import HistoryTab from './components/HistoryTab.vue'
import DiagnosticsTab from './components/DiagnosticsTab.vue'

const tabs = [
  { id: 'control', label: 'Control (LLM)', component: ControlTab },
  { id: 'camera', label: 'Cámara + VLM', component: CameraTab },
  { id: 'vla', label: 'VLA (OmniVLA)', component: VlaTab },
  { id: 'history', label: 'Historial', component: HistoryTab },
  { id: 'diagnostics', label: 'Diagnóstico', component: DiagnosticsTab }
]
const active = ref(localStorage.getItem('tab') || 'control')
const current = computed(() => tabs.find((t) => t.id === active.value) || tabs[0])
function select(id) {
  active.value = id
  localStorage.setItem('tab', id)
}

const stopping = ref(false)
const stopError = ref('')
async function stopAll() {
  stopping.value = true
  stopError.value = ''
  try {
    await api('/stop', { method: 'POST' })
  } catch (e) {
    stopError.value = e.message
  } finally {
    stopping.value = false
  }
}

const pills = computed(() => {
  const d = store.diagnostics
  if (!d) return [{ label: 'Backend', state: store.diagnosticsError ? 'bad' : 'wait' }]
  const bridge = d.bridge || {}
  const status = bridge.status || {}
  const esp32 = !bridge.ok ? 'bad' : status.simulation ? 'warn' : status.esp32_connected ? 'ok' : 'bad'
  const omni = d.omnivla || {}
  return [
    { label: 'Backend', state: 'ok' },
    { label: 'Puente ROS', state: bridge.ok ? 'ok' : 'bad' },
    { label: status.simulation ? 'ESP32 (simulación)' : 'ESP32', state: esp32 },
    { label: 'Cámara', state: d.camera?.configured ? 'ok' : 'warn' },
    { label: 'LLM', state: d.llm?.configured ? 'ok' : 'bad' },
    { label: 'VLM', state: d.vlm?.configured ? 'ok' : 'bad' },
    {
      label: omni.status === 'loading' ? 'OmniVLA (cargando)' : 'OmniVLA',
      state: omni.ok ? 'ok' : omni.status === 'loading' ? 'warn' : 'bad'
    },
    { label: d.history?.backend === 'mongodb' ? 'MongoDB' : 'Historial (memoria)', state: d.history?.ok ? (d.history.backend === 'mongodb' ? 'ok' : 'warn') : 'bad' }
  ]
})

let timer
onMounted(() => {
  loadCamera()
  refreshDiagnostics()
  timer = setInterval(refreshDiagnostics, 8000)
  window.addEventListener('keydown', onEscape)
})
onBeforeUnmount(() => {
  clearInterval(timer)
  window.removeEventListener('keydown', onEscape)
})
function onEscape(event) {
  if (event.key === 'Escape') stopAll()
}
</script>

<template>
  <header class="top">
    <div class="brand">
      <strong>Carrito ESP32</strong>
      <span class="muted small">micro-ROS · LLM · VLM · OmniVLA</span>
    </div>
    <div class="pills">
      <span v-for="p in pills" :key="p.label" class="pill" :class="p.state">{{ p.label }}</span>
    </div>
    <button class="danger stop" :disabled="stopping" title="También con la tecla Esc" @click="stopAll">
      PARAR TODO
    </button>
  </header>
  <p v-if="stopError" class="error banner">{{ stopError }}</p>

  <nav class="tabs">
    <button
      v-for="t in tabs"
      :key="t.id"
      class="tab"
      :class="{ active: t.id === active }"
      @click="select(t.id)"
    >
      {{ t.label }}
    </button>
  </nav>

  <main>
    <KeepAlive>
      <component :is="current.component" :key="current.id" @navigate="select" />
    </KeepAlive>
  </main>
</template>

<style scoped>
.top {
  position: sticky;
  top: 0;
  z-index: 10;
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 10px 20px;
  background: #1b2030;
  color: #fff;
}
.brand {
  display: grid;
}
.brand .muted {
  color: #aab2c5;
}
.pills {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  flex: 1;
}
.pill {
  font-size: 0.78rem;
  padding: 3px 9px;
  border-radius: 999px;
  background: #3a4256;
  color: #dfe3ee;
}
.pill::before {
  content: '';
  display: inline-block;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  margin-right: 6px;
  background: #8890a3;
  vertical-align: 1px;
}
.pill.ok::before {
  background: #4cd07d;
}
.pill.warn::before {
  background: #f0b429;
}
.pill.bad::before {
  background: #ff6b5f;
}
.stop {
  font-size: 1rem;
  padding: 10px 18px;
  letter-spacing: 0.03em;
}
.banner {
  margin: 8px 20px 0;
}
.tabs {
  display: flex;
  gap: 4px;
  padding: 12px 20px 0;
  border-bottom: 1px solid var(--line);
  overflow-x: auto;
}
.tab {
  background: transparent;
  color: var(--muted);
  border-radius: 8px 8px 0 0;
  border: 1px solid transparent;
  border-bottom: none;
  white-space: nowrap;
}
.tab.active {
  background: var(--card);
  color: var(--ink);
  border-color: var(--line);
  margin-bottom: -1px;
}
main {
  padding: 16px 20px 40px;
  max-width: 1280px;
}
@media (max-width: 860px) {
  .top {
    flex-wrap: wrap;
  }
}
</style>
