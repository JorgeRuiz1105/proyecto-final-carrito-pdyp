<script setup>
import { ref, onActivated, onDeactivated, onBeforeUnmount } from 'vue'
import { api, describeStep } from '../api.js'

const text = ref('')
const execute = ref(true)
const busy = ref(false)
const error = ref('')
const result = ref(null)
const examples = [
  'Avanza 50 cm y gira a la derecha',
  'Haz un cuadrado de 40 cm de lado',
  'Retrocede medio metro y da media vuelta',
  'Ve 30 cm a la izquierda'
]

async function send() {
  const value = text.value.trim()
  if (!value || busy.value) return
  busy.value = true
  error.value = ''
  try {
    result.value = await api('/motion/command', { method: 'POST', body: { text: value, execute: execute.value } })
  } catch (e) {
    error.value = e.message
  } finally {
    busy.value = false
  }
}

async function executePlan() {
  if (!result.value?.steps?.length) return
  error.value = ''
  try {
    const sent = await api('/motion/execute', { method: 'POST', body: { steps: result.value.steps } })
    result.value = { ...result.value, executed: true, estimatedSeconds: sent.estimatedSeconds }
  } catch (e) {
    error.value = e.message
  }
}

const cm = ref(20)
const deg = ref(90)
const manualError = ref('')
async function manual(action) {
  manualError.value = ''
  const value = action === 'forward' || action === 'backward' ? cm.value : deg.value
  try {
    await api('/motion/manual', { method: 'POST', body: { action, value } })
  } catch (e) {
    manualError.value = e.message
  }
}

const speed = ref(0.7)
const driving = ref('')
let driveTimer = null
const directions = {
  up: [1, 0],
  down: [-1, 0],
  left: [0, 1],
  right: [0, -1]
}
function sendDrive(dir) {
  const [l, a] = directions[dir]
  api('/motion/drive', {
    method: 'POST',
    body: { linear: l * speed.value, angular: a * speed.value, ttlMs: 500 }
  }).catch((e) => {
    manualError.value = e.message
    releaseDrive()
  })
}
function pressDrive(dir) {
  if (driving.value === dir) return
  releaseDrive(false)
  manualError.value = ''
  driving.value = dir
  sendDrive(dir)
  driveTimer = setInterval(() => sendDrive(dir), 200)   // se renueva antes de que caduque (500 ms)
}
function releaseDrive(sendStop = true) {
  if (driveTimer) clearInterval(driveTimer)
  driveTimer = null
  if (driving.value && sendStop) {
    api('/motion/drive', { method: 'POST', body: { linear: 0, angular: 0, ttlMs: 100 } }).catch(() => {})
  }
  driving.value = ''
}
const keyMap = { ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right' }
function onKeyDown(event) {
  const dir = keyMap[event.key]
  if (!dir || event.target.tagName === 'INPUT' || event.target.tagName === 'TEXTAREA') return
  event.preventDefault()
  pressDrive(dir)
}
function onKeyUp(event) {
  if (keyMap[event.key] && driving.value === keyMap[event.key]) releaseDrive()
}

const status = ref(null)
const statusError = ref('')
let statusTimer = null
async function refreshStatus() {
  try {
    status.value = await api('/motion/status')
    statusError.value = ''
  } catch (e) {
    statusError.value = e.message
  }
}

onActivated(() => {
  refreshStatus()
  statusTimer = setInterval(refreshStatus, 700)
  window.addEventListener('keydown', onKeyDown)
  window.addEventListener('keyup', onKeyUp)
})
onDeactivated(cleanup)
onBeforeUnmount(cleanup)
function cleanup() {
  clearInterval(statusTimer)
  releaseDrive()
  window.removeEventListener('keydown', onKeyDown)
  window.removeEventListener('keyup', onKeyUp)
}

const modeLabels = { idle: 'Quieto', plan: 'Ejecutando plan', drive: 'Conducción directa' }
</script>

<template>
  <div class="grid-2">
    <section class="card">
      <h2>Órdenes en lenguaje natural (LLM)</h2>
      <p class="muted small">
        El LLM convierte la orden en pasos; el backend los valida antes de enviarlos al carro.
      </p>
      <div class="row">
        <input v-model="text" type="text" maxlength="300" placeholder="Ej: avanza 50 cm y gira a la derecha"
               @keyup.enter="send" />
        <button :disabled="busy || !text.trim()" @click="send">{{ busy ? 'Pensando...' : 'Enviar' }}</button>
      </div>
      <label class="inline" style="margin-top: 8px">
        <input v-model="execute" type="checkbox" />
        Ejecutar en el carro (desmárcalo para solo ver el plan)
      </label>
      <div class="chips">
        <button v-for="ex in examples" :key="ex" class="chip" @click="text = ex">{{ ex }}</button>
      </div>
      <p v-if="error" class="error">{{ error }}</p>

      <div v-if="result" class="plan">
        <p><strong>{{ result.message || 'Plan' }}</strong></p>
        <ol v-if="result.steps.length">
          <li v-for="(s, i) in result.steps" :key="i">{{ describeStep(s) }}</li>
        </ol>
        <p v-else class="muted">Sin pasos de movimiento.</p>
        <p class="muted small">
          LLM: {{ result.llmMs }} ms
          <span v-if="result.executed"> · enviado al carro (≈ {{ result.estimatedSeconds }} s)</span>
          <span v-else> · no ejecutado</span>
        </p>
        <button v-if="!result.executed && result.steps.length" class="secondary" @click="executePlan">
          Ejecutar este plan
        </button>
      </div>
    </section>

    <section class="card">
      <h2>Control manual</h2>
      <h3 class="muted small" style="margin-top: 10px">Pasos medidos (usan la calibración)</h3>
      <div class="row">
        <label class="inline">cm <input v-model.number="cm" type="number" min="1" max="200" /></label>
        <button class="secondary" @click="manual('forward')">Avanzar</button>
        <button class="secondary" @click="manual('backward')">Retroceder</button>
      </div>
      <div class="row" style="margin-top: 8px">
        <label class="inline">grados <input v-model.number="deg" type="number" min="1" max="360" /></label>
        <button class="secondary" @click="manual('left')">Girar izq.</button>
        <button class="secondary" @click="manual('right')">Girar der.</button>
      </div>

      <h3 class="muted small" style="margin-top: 16px">Conducción directa (mantén pulsado o usa las flechas)</h3>
      <div class="pad-wrap">
        <div class="pad">
          <span></span>
          <button class="padbtn" :class="{ on: driving === 'up' }" @pointerdown="pressDrive('up')"
                  @pointerup="releaseDrive()" @pointerleave="releaseDrive()" @pointercancel="releaseDrive()">▲</button>
          <span></span>
          <button class="padbtn" :class="{ on: driving === 'left' }" @pointerdown="pressDrive('left')"
                  @pointerup="releaseDrive()" @pointerleave="releaseDrive()" @pointercancel="releaseDrive()">◀</button>
          <button class="padbtn stopbtn" @click="releaseDrive()">■</button>
          <button class="padbtn" :class="{ on: driving === 'right' }" @pointerdown="pressDrive('right')"
                  @pointerup="releaseDrive()" @pointerleave="releaseDrive()" @pointercancel="releaseDrive()">▶</button>
          <span></span>
          <button class="padbtn" :class="{ on: driving === 'down' }" @pointerdown="pressDrive('down')"
                  @pointerup="releaseDrive()" @pointerleave="releaseDrive()" @pointercancel="releaseDrive()">▼</button>
          <span></span>
        </div>
        <label class="speed">
          Velocidad {{ speed.toFixed(2) }}
          <input v-model.number="speed" type="range" min="0.3" max="1" step="0.05" />
        </label>
      </div>
      <p v-if="manualError" class="error">{{ manualError }}</p>

      <h3 class="muted small" style="margin-top: 16px">Estado del puente ROS</h3>
      <p v-if="statusError" class="error">{{ statusError }}</p>
      <dl v-else-if="status" class="kv">
        <dt>ESP32</dt>
        <dd>
          <span v-if="status.simulation" class="warn-text">modo simulación (sin ROS)</span>
          <span v-else-if="status.esp32_connected" class="ok-text">conectado (suscrito a /cmd_vel)</span>
          <span v-else-if="status.esp32_stale" class="bad-text">
            registrado, pero sin datos hace {{ status.esp32_heartbeat_age_s }} s: colgado o sin WiFi (pulsa RST)
          </span>
          <span v-else class="bad-text">no conectado al agente micro-ROS</span>
        </dd>
        <dt>Estado</dt>
        <dd>
          {{ modeLabels[status.mode] || status.mode }}
          <span v-if="status.current"> · paso {{ status.index }}/{{ status.total }}: {{ status.current }}</span>
        </dd>
        <dt>/cmd_vel</dt>
        <dd>linear {{ status.linear }} · angular {{ status.angular }}</dd>
        <dt>HC-SR04</dt>
        <dd>
          <span v-if="status.distance_cm == null" class="muted">sin lectura (firmware sin sensor)</span>
          <span v-else :class="status.obstacle ? 'bad-text' : ''">
            {{ status.distance_cm }} cm<span v-if="status.obstacle"> · obstáculo: avance bloqueado</span>
          </span>
        </dd>
        <dt>Última parada</dt>
        <dd>{{ status.last_stop_reason === 'obstacle' ? 'por obstáculo' : status.last_stop_reason || '—' }}</dd>
      </dl>
    </section>
  </div>
</template>

<style scoped>
.plan {
  margin-top: 14px;
  border-top: 1px solid var(--line);
  padding-top: 10px;
}
.plan ol {
  margin: 6px 0;
  padding-left: 20px;
}
.pad-wrap {
  display: flex;
  gap: 20px;
  align-items: center;
  flex-wrap: wrap;
}
.pad {
  display: grid;
  grid-template-columns: repeat(3, 56px);
  grid-template-rows: repeat(3, 56px);
  gap: 6px;
  touch-action: none;
  user-select: none;
}
.padbtn {
  font-size: 1.2rem;
  background: #eef1f7;
  color: var(--ink);
  border: 1px solid #c6ccd8;
  padding: 0;
}
.padbtn.on {
  background: var(--accent);
  color: #fff;
}
.stopbtn {
  color: var(--bad);
}
.speed {
  display: grid;
  gap: 4px;
  font-size: 0.85rem;
  color: var(--muted);
}
</style>
