<script setup>
import { ref, computed, onActivated } from 'vue'
import { api } from '../api.js'
import { store, refreshDiagnostics } from '../store.js'

const emit = defineEmits(['navigate'])
const d = computed(() => store.diagnostics)
const loading = ref(false)
async function refresh() {
  loading.value = true
  await refreshDiagnostics()
  await loadConfig()
  loading.value = false
}

const calibration = ref(null)
async function loadConfig() {
  try {
    calibration.value = await api('/motion/config')
  } catch {
    calibration.value = null
  }
}

const tests = ref({})
async function runTest(name, fn) {
  tests.value[name] = { running: true }
  const started = performance.now()
  try {
    const detail = await fn()
    tests.value[name] = { ok: true, detail, ms: Math.round(performance.now() - started) }
  } catch (e) {
    tests.value[name] = { ok: false, detail: e.message, ms: Math.round(performance.now() - started) }
  }
}
const testBridge = () => runTest('bridge', async () => {
  const s = await api('/motion/status')
  if (s.simulation) return 'Puente en modo simulación'
  if (s.esp32_connected) return 'ESP32 suscrito a /cmd_vel'
  if (s.esp32_stale) throw new Error(`El ESP32 está registrado pero no envía datos hace ${s.esp32_heartbeat_age_s} s`)
  throw new Error('Puente OK, pero el ESP32 no está conectado')
})
const testWiggle = () => runTest('wiggle', async () => {
  await api('/motion/manual', { method: 'POST', body: { action: 'left', value: 15 } })
  return 'Enviado: girar 15° a la izquierda (mira si el carro se mueve)'
})
const testCamera = () => runTest('camera', async () => {
  const res = await fetch(`/api/camera/snapshot?t=${Date.now()}`)
  if (!res.ok) throw new Error((await res.json().catch(() => ({}))).error || `Error ${res.status}`)
  return `Foto capturada por el backend en ${res.headers.get('X-Capture-Ms')} ms`
})
const testLlm = () => runTest('llm', async () => {
  const r = await api('/motion/command', { method: 'POST', body: { text: 'avanza 20 cm', execute: false } })
  return `${r.message} (${r.llmMs} ms, sin mover el carro)`
})

const bridgeStatus = computed(() => d.value?.bridge?.status || {})

onActivated(refresh)
</script>

<template>
  <div class="stack">
    <div class="row" style="justify-content: space-between">
      <p class="muted small" style="margin: 0">
        Revisa de abajo hacia arriba: puente ROS → ESP32 → cámara → modelos. Así se aísla la capa que falla.
      </p>
      <button class="secondary" :disabled="loading" @click="refresh">Actualizar</button>
    </div>
    <p v-if="store.diagnosticsError" class="error">{{ store.diagnosticsError }}</p>

    <div v-if="d" class="cards">
      <section class="card">
        <h3>1 · Puente ROS 2 y ESP32</h3>
        <dl class="kv">
          <dt>Puente</dt>
          <dd :class="d.bridge.ok ? 'ok-text' : 'bad-text'">{{ d.bridge.ok ? 'responde' : d.bridge.error }}</dd>
          <template v-if="d.bridge.ok">
            <dt>ESP32</dt>
            <dd>
              <span v-if="bridgeStatus.simulation" class="warn-text">simulación (SIMULATION=1)</span>
              <span v-else-if="bridgeStatus.esp32_connected" class="ok-text">conectado</span>
              <span v-else-if="bridgeStatus.esp32_stale" class="bad-text">
                registrado, pero sin datos hace {{ bridgeStatus.esp32_heartbeat_age_s }} s: colgado o sin WiFi
              </span>
              <span v-else class="bad-text">
                no conectado: revisa el monitor serie, agent_ip y que el ESP32 esté en la red del hotspot
              </span>
            </dd>
            <dt>Nodos ROS</dt>
            <dd>{{ (bridgeStatus.nodes || []).join(', ') || '—' }}</dd>
            <dt>HC-SR04</dt>
            <dd>{{ bridgeStatus.distance_cm == null ? 'sin lectura' : bridgeStatus.distance_cm + ' cm' }}</dd>
          </template>
        </dl>
        <div class="row tests">
          <button class="secondary" @click="testBridge">Probar puente</button>
          <button class="secondary" @click="testWiggle">Mover 15°</button>
        </div>
        <p v-for="k in ['bridge', 'wiggle']" v-show="tests[k]" :key="k" class="small"
           :class="tests[k]?.ok ? 'ok-text' : 'bad-text'">
          {{ tests[k]?.running ? 'Probando...' : tests[k]?.detail }}
        </p>
      </section>

      <section class="card">
        <h3>2 · Cámara</h3>
        <dl class="kv">
          <dt>URL</dt>
          <dd>{{ d.camera.configured ? d.camera.input : 'sin configurar' }}</dd>
          <dt>Tipo</dt>
          <dd>{{ d.camera.kind === 'ipwebcam' ? 'IP Webcam (/video y /shot.jpg)' : d.camera.kind }}</dd>
        </dl>
        <div class="row tests">
          <button class="secondary" :disabled="!d.camera.configured" @click="testCamera">Foto desde el backend</button>
          <button class="secondary" @click="emit('navigate', 'camera')">Ir a Cámara</button>
        </div>
        <p v-if="tests.camera" class="small" :class="tests.camera.ok ? 'ok-text' : 'bad-text'">
          {{ tests.camera.running ? 'Probando...' : tests.camera.detail }}
        </p>
      </section>

      <section class="card">
        <h3>3 · LLM (Groq) y VLM (OpenRouter)</h3>
        <dl class="kv">
          <dt>LLM</dt>
          <dd :class="d.llm.configured ? '' : 'bad-text'">{{ d.llm.model }} {{ d.llm.configured ? '' : '· falta LLM_API_KEY' }}</dd>
          <dt>VLM</dt>
          <dd :class="d.vlm.configured ? '' : 'bad-text'">{{ d.vlm.model }} {{ d.vlm.configured ? '' : '· falta OPENROUTER_API_KEY' }}</dd>
        </dl>
        <div class="row tests">
          <button class="secondary" :disabled="!d.llm.configured" @click="testLlm">Probar LLM (sin mover)</button>
        </div>
        <p v-if="tests.llm" class="small" :class="tests.llm.ok ? 'ok-text' : 'bad-text'">
          {{ tests.llm.running ? 'Probando...' : tests.llm.detail }}
        </p>
      </section>

      <section class="card">
        <h3>4 · OmniVLA-edge</h3>
        <dl class="kv">
          <dt>Estado</dt>
          <dd :class="d.omnivla.ok ? 'ok-text' : d.omnivla.status === 'loading' ? 'warn-text' : 'bad-text'">
            {{ d.omnivla.status }}<span v-if="d.omnivla.error"> · {{ d.omnivla.error }}</span>
          </dd>
          <dt>Dispositivo</dt>
          <dd>{{ d.omnivla.device || '—' }}</dd>
          <template v-if="d.omnivla.gpu?.available">
            <dt>GPU</dt>
            <dd>{{ d.omnivla.gpu.name }} · {{ d.omnivla.gpu.memory_allocated_mb }} / {{ d.omnivla.gpu.memory_total_mb }} MB</dd>
          </template>
          <dt>Carga</dt>
          <dd>{{ d.omnivla.load_seconds ? d.omnivla.load_seconds + ' s' : '—' }}</dd>
        </dl>
        <div class="row tests">
          <button class="secondary" @click="emit('navigate', 'vla')">Probar en la pestaña VLA</button>
        </div>
      </section>

      <section class="card">
        <h3>5 · Historial</h3>
        <dl class="kv">
          <dt>Almacén</dt>
          <dd>{{ d.history.backend === 'mongodb' ? 'MongoDB Atlas (' + d.history.database + ')' : 'memoria' }}</dd>
          <dt>Estado</dt>
          <dd :class="d.history.ok ? 'ok-text' : 'bad-text'">
            {{ d.history.ok ? (d.history.ping_ms != null ? 'ping ' + d.history.ping_ms + ' ms' : 'OK') : d.history.message }}
          </dd>
        </dl>
        <p v-if="d.history.backend !== 'mongodb'" class="muted small">{{ d.history.message }}</p>
      </section>

      <section v-if="calibration" class="card">
        <h3>Calibración del puente (docker-compose / .env)</h3>
        <dl class="kv">
          <dt>CM_PER_SEC</dt><dd>{{ calibration.cm_per_sec }}</dd>
          <dt>DEG_PER_SEC</dt><dd>{{ calibration.deg_per_sec }}</dd>
          <dt>LINEAR / ANGULAR</dt><dd>{{ calibration.linear_speed }} / {{ calibration.angular_speed }}</dd>
          <dt>OBSTACLE_STOP_CM</dt><dd>{{ calibration.obstacle_stop_cm || 'desactivado' }}</dd>
        </dl>
        <p class="muted small">nuevo = actual × real / pedido (mide con cinta: avanzar 100 cm, girar 90°).</p>
      </section>
    </div>
  </div>
</template>

<style scoped>
.cards {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(340px, 1fr));
  gap: 16px;
}
.tests {
  margin-top: 12px;
}
</style>
