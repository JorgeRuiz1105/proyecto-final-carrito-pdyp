<script setup>
import { ref, computed, onActivated, onDeactivated, onBeforeUnmount } from 'vue'
import { api, describeStep } from '../api.js'
import { store } from '../store.js'

const instruction = ref('')
const goalEn = ref('')
const mode = ref('')
const maxIterations = ref(null)
const starting = ref(false)
const error = ref('')
const run = ref(null)
const examples = ['Ve hacia la botella de Coca-Cola', 'Acércate a la silla roja', 'Ve hacia la puerta', 'Sigue la pared']

const stateLabels = {
  idle: 'Sin ejecuciones',
  running: 'En ejecución',
  arrived: 'Llegó al objetivo',
  not_reached: 'Se detuvo sin llegar',
  max_iterations: 'Sin llegar (máximo de iteraciones)',
  stopped: 'Detenido',
  error: 'Error'
}
const running = computed(() => run.value?.running === true)

async function refresh() {
  try {
    run.value = await api('/vla/status')
    if (!settings.value && run.value.settings) settings.value = { ...run.value.settings }
  } catch (e) {
    if (running.value) error.value = e.message
  }
}

async function start() {
  const text = instruction.value.trim()
  if (!text || starting.value || running.value) return
  starting.value = true
  error.value = ''
  probeResult.value = null
  try {
    await api('/vla/run', {
      method: 'POST',
      body: {
        instruction: text,
        goalEn: goalEn.value.trim() || null,
        mode: mode.value || null,
        maxIterations: maxIterations.value || null
      }
    })
    await refresh()
  } catch (e) {
    error.value = e.message
  } finally {
    starting.value = false
  }
}

async function stop() {
  try {
    run.value = await api('/vla/stop', { method: 'POST' })
  } catch (e) {
    error.value = e.message
  }
}

const probing = ref(false)
const probeResult = ref(null)
async function probe() {
  probing.value = true
  error.value = ''
  try {
    probeResult.value = await api('/vla/probe', {
      method: 'POST',
      body: { instruction: instruction.value.trim() || null, goalEn: goalEn.value.trim() || null }
    })
  } catch (e) {
    error.value = e.message
  } finally {
    probing.value = false
  }
}

const settings = ref(null)
const showSettings = ref(false)
const settingsMsg = ref('')
const settingsError = ref('')
const fields = [
  ['maxIterations', 'Máx. iteraciones', 1],
  ['waypointIndex', 'Waypoint perseguido (0-7)', 1],
  ['waypointScale', 'Escala de waypoints', 0.1],
  ['minTurnDeg', 'Giro mínimo (°)', 1],
  ['maxTurnDeg', 'Giro máximo (°)', 1],
  ['minForwardCm', 'Avance mínimo (cm)', 1],
  ['maxForwardCm', 'Avance máximo (cm)', 1],
  ['settleMs', 'Espera tras moverse (ms)', 50],
  ['stopPatience', 'Iteraciones quietas para llegar', 1],
  ['continuousLinear', 'Continuo: velocidad de avance', 0.05],
  ['continuousAngularGain', 'Continuo: ganancia de giro', 0.1],
  ['continuousMaxAngular', 'Continuo: giro máximo', 0.05],
  ['continuousPeriodMs', 'Continuo: periodo (ms)', 50],
  ['continuousTtlMs', 'Continuo: caducidad orden (ms)', 50]
]
async function saveSettings() {
  settingsMsg.value = ''
  settingsError.value = ''
  try {
    const res = await api('/vla/settings', { method: 'PUT', body: settings.value })
    settings.value = { ...res.settings }
    settingsMsg.value = 'Guardado. Se aplica en la próxima ejecución (se pierde al reiniciar el backend).'
  } catch (e) {
    settingsError.value = e.message
  }
}

const PLOT = 220
function buildPlot(points, index) {
  if (!points?.length) return null
  const reach = Math.max(0.3, ...points.map((p) => Math.max(Math.abs(p.x_m), Math.abs(p.y_m))))
  // Si algún punto queda detrás del carro, el origen sube para que se vea
  const behind = points.some((p) => p.x_m < -0.02)
  const originY = behind ? PLOT * 0.6 : PLOT - 14
  const scale = ((behind ? PLOT * 0.55 : PLOT * 0.85)) / reach
  const toXY = (p) => ({ x: PLOT / 2 - p.y_m * scale, y: originY - p.x_m * scale })
  const xy = [{ x: PLOT / 2, y: originY }, ...points.map(toXY)]
  return {
    line: xy.map((p) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(' '),
    points: xy.slice(1),
    chosen: xy[(index ?? 4) + 1],
    originY,
    reachCm: Math.round(reach * 100)
  }
}
const runPlot = computed(() => buildPlot(run.value?.lastWaypoints, run.value?.waypointIndex))
const probePlot = computed(() => buildPlot(probeResult.value?.waypoints, probeResult.value?.waypointIndex))

function entryAction(entry) {
  if (entry.vlmConfirmation === true) return 'El VLM confirma la llegada'
  if (entry.vlmConfirmation === false) return 'El VLM no ve el objetivo delante'
  if (entry.obstacleCm != null) return `Obstáculo a ${entry.obstacleCm} cm (HC-SR04)`
  if (entry.idle) return 'sin movimiento'
  if (entry.steps?.length) return entry.steps.map(describeStep).join(', luego ')
  return `velocidad: avance ${entry.linear}, giro ${entry.angular}`
}

let timer = null
onActivated(() => {
  refresh()
  timer = setInterval(() => {
    if (running.value || !run.value) refresh()
  }, 700)
})
onDeactivated(() => clearInterval(timer))
onBeforeUnmount(() => clearInterval(timer))
</script>

<template>
  <div class="stack">
    <section class="card">
      <h2>Instrucción con visión (VLA · OmniVLA-edge en tu GPU)</h2>
      <p class="muted small">
        OmniVLA mira la cámara y propone una trayectoria; el carro sigue un tramo y vuelve a mirar.
        Al detenerse, el VLM confirma una sola vez si llegó.
      </p>
      <div class="row">
        <input v-model="instruction" type="text" maxlength="200" placeholder="Ej: ve hacia la botella de Coca-Cola"
               :disabled="running" @keyup.enter="start" />
        <button v-if="!running" :disabled="starting || !instruction.trim() || !store.camera.configured" @click="start">
          {{ starting ? 'Iniciando...' : 'Iniciar' }}
        </button>
        <button v-else class="danger" @click="stop">Detener</button>
        <button class="secondary" :disabled="running || probing || (!instruction.trim() && !goalEn.trim())"
                title="Una sola inferencia, sin mover el carro" @click="probe">
          {{ probing ? 'Probando...' : 'Probar sin mover' }}
        </button>
      </div>
      <div class="row" style="margin-top: 8px">
        <input v-model="goalEn" type="text" maxlength="150" :disabled="running"
               placeholder="Objetivo en inglés (opcional, ej: red chair). Vacío = lo traduce el LLM" />
        <select v-model="mode" :disabled="running" title="Modo de control">
          <option value="">Modo: el de los ajustes</option>
          <option value="step">Paso a paso</option>
          <option value="continuous">Continuo</option>
        </select>
        <label class="inline">Máx. <input v-model.number="maxIterations" type="number" min="1" max="60"
                                          placeholder="25" :disabled="running" /></label>
      </div>
      <div class="chips">
        <button v-for="ex in examples" :key="ex" class="chip" :disabled="running" @click="instruction = ex">{{ ex }}</button>
      </div>
      <p v-if="!store.camera.configured" class="error">Configura primero la cámara en la pestaña Cámara + VLM.</p>
      <p v-if="error" class="error">{{ error }}</p>
    </section>

    <section v-if="probeResult" class="card">
      <h3>Prueba sin mover · OmniVLA recibe "{{ probeResult.goalEn }}"</h3>
      <div class="vla-body">
        <div class="visuals">
          <div class="frame"><img :src="probeResult.image" alt="Fotograma de la prueba" /></div>
          <svg v-if="probePlot" class="traj" :viewBox="`0 0 ${PLOT} ${PLOT}`" role="img" aria-label="Trayectoria">
            <line :x1="PLOT / 2" y1="0" :x2="PLOT / 2" :y2="PLOT" class="axis" />
            <polyline :points="probePlot.line" class="path" />
            <circle v-for="(p, i) in probePlot.points" :key="i" :cx="p.x" :cy="p.y" r="3" class="pt" />
            <circle v-if="probePlot.chosen" :cx="probePlot.chosen.x" :cy="probePlot.chosen.y" r="6" class="chosen" />
            <rect :x="PLOT / 2 - 7" :y="probePlot.originY - 4" width="14" height="10" rx="2" class="robot" />
            <text x="6" y="14" class="lbl">alcance {{ probePlot.reachCm }} cm</text>
          </svg>
        </div>
        <dl class="kv">
          <dt>Inferencia</dt><dd>{{ Math.round(probeResult.inferenceMs) }} ms en {{ probeResult.device }} · captura {{ probeResult.captureMs }} ms</dd>
          <dt>Waypoint {{ probeResult.waypointIndex }}</dt>
          <dd>{{ probeResult.stepDecision.angleDeg }}° · {{ probeResult.stepDecision.distanceCm }} cm</dd>
          <dt>Modo paso</dt>
          <dd>{{ probeResult.stepDecision.idle ? probeResult.stepDecision.reason
            : probeResult.stepDecision.steps.map(describeStep).join(', luego ') }}</dd>
          <dt>Modo continuo</dt><dd>{{ probeResult.velocityDecision.reason }}</dd>
          <dt>Traducido</dt><dd>{{ probeResult.translated ? 'sí (LLM)' : 'no' }} · objetivo: {{ probeResult.targetEs }}</dd>
        </dl>
      </div>
    </section>

    <section v-if="run && run.state !== 'idle'" class="card">
      <div class="vla-body">
        <div class="visuals">
          <div class="frame">
            <img v-if="run.lastImage" :src="run.lastImage" alt="Último fotograma analizado" />
            <span v-else>Esperando el primer fotograma...</span>
          </div>
          <svg v-if="runPlot" class="traj" :viewBox="`0 0 ${PLOT} ${PLOT}`" role="img" aria-label="Trayectoria">
            <line :x1="PLOT / 2" y1="0" :x2="PLOT / 2" :y2="PLOT" class="axis" />
            <polyline :points="runPlot.line" class="path" />
            <circle v-for="(p, i) in runPlot.points" :key="i" :cx="p.x" :cy="p.y" r="3" class="pt" />
            <circle v-if="runPlot.chosen" :cx="runPlot.chosen.x" :cy="runPlot.chosen.y" r="6" class="chosen" />
            <rect :x="PLOT / 2 - 7" :y="runPlot.originY - 4" width="14" height="10" rx="2" class="robot" />
            <text x="6" y="14" class="lbl">alcance {{ runPlot.reachCm }} cm</text>
          </svg>
        </div>
        <div>
          <p class="state" :class="run.state">
            {{ stateLabels[run.state] || run.state }}
            <span class="muted">· iteración {{ run.iteration }} de {{ run.maxIterations }} · {{ run.elapsedSeconds }} s
              · modo {{ run.mode === 'continuous' ? 'continuo' : 'paso' }}</span>
          </p>
          <p class="message">{{ run.message }}</p>
          <p class="muted small">
            Instrucción: {{ run.instruction }}
            <span v-if="run.goalEn"> · OmniVLA recibe: "{{ run.goalEn }}"</span>
            · inferencia media {{ run.avgInferenceMs }} ms · captura media {{ run.avgCaptureMs }} ms
          </p>
          <ol class="log">
            <li v-for="entry in [...run.log].reverse()" :key="entry.iteration" :value="entry.iteration">
              <span>{{ entry.reason }}</span>
              <span class="muted"> · {{ entry.inferenceMs }} ms</span><br />
              <strong :class="{ 'bad-text': entry.vlmConfirmation === false || entry.obstacleCm != null }">
                {{ entryAction(entry) }}
              </strong>
              <span v-if="entry.note" class="warn-text"> · {{ entry.note }}</span>
            </li>
          </ol>
        </div>
      </div>
    </section>

    <section class="card">
      <div class="row" style="justify-content: space-between">
        <h3 style="margin: 0">Ajustes del VLA (calibración)</h3>
        <button class="secondary" @click="showSettings = !showSettings">{{ showSettings ? 'Ocultar' : 'Mostrar' }}</button>
      </div>
      <div v-if="showSettings && settings" class="settings">
        <label class="field">
          <span>Modo por defecto</span>
          <select v-model="settings.mode">
            <option value="step">Paso a paso (robusto)</option>
            <option value="continuous">Continuo (fluido)</option>
          </select>
        </label>
        <label v-for="[key, label, step] in fields" :key="key" class="field">
          <span>{{ label }}</span>
          <input v-model.number="settings[key]" type="number" :step="step" />
        </label>
        <label class="field check">
          <input v-model="settings.confirmWithVlm" type="checkbox" />
          <span>Confirmar la llegada con el VLM</span>
        </label>
        <div class="row">
          <button :disabled="running" @click="saveSettings">Guardar ajustes</button>
          <span v-if="settingsMsg" class="ok-text small">{{ settingsMsg }}</span>
        </div>
        <p v-if="settingsError" class="error">{{ settingsError }}</p>
      </div>
    </section>
  </div>
</template>

<style scoped>
.vla-body {
  display: grid;
  grid-template-columns: minmax(0, 320px) 1fr;
  gap: 16px;
  align-items: start;
}
.visuals {
  display: grid;
  gap: 10px;
}
.traj {
  width: 100%;
  background: #f7f8fb;
  border: 1px solid var(--line);
  border-radius: 8px;
}
.traj .axis {
  stroke: var(--line);
  stroke-dasharray: 4 4;
}
.traj .path {
  fill: none;
  stroke: var(--accent);
  stroke-width: 2;
}
.traj .pt {
  fill: var(--accent);
}
.traj .chosen {
  fill: none;
  stroke: var(--bad);
  stroke-width: 2;
}
.traj .robot {
  fill: var(--ink);
}
.traj .lbl {
  font-size: 10px;
  fill: var(--muted);
}
.state {
  margin: 0 0 6px;
  font-weight: 600;
}
.state.running {
  color: var(--warn);
}
.state.arrived {
  color: var(--ok);
}
.state.error,
.state.not_reached,
.state.max_iterations {
  color: var(--bad);
}
.message {
  margin: 0 0 6px;
}
.log {
  margin: 10px 0 0;
  padding-left: 22px;
  font-size: 0.88rem;
  max-height: 340px;
  overflow-y: auto;
}
.log li {
  margin-bottom: 6px;
}
.settings {
  margin-top: 12px;
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(230px, 1fr));
  gap: 10px 16px;
}
.field {
  display: grid;
  gap: 4px;
  font-size: 0.85rem;
  color: var(--muted);
}
.field input[type='number'] {
  width: 100%;
}
.field.check {
  display: flex;
  align-items: center;
}
@media (max-width: 860px) {
  .vla-body {
    grid-template-columns: 1fr;
  }
}
</style>
