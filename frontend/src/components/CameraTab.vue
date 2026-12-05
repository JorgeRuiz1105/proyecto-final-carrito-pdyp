<script setup>
import { ref, watch, onActivated, onDeactivated } from 'vue'
import { api } from '../api.js'
import { store, saveCamera } from '../store.js'

const url = ref(store.camera.input || localStorage.getItem('camUrl') || '')
const saving = ref(false)
const urlError = ref('')
watch(() => store.camera.input, (value) => {
  if (value && !url.value) url.value = value
})

async function save() {
  saving.value = true
  urlError.value = ''
  try {
    await saveCamera(url.value.trim())
    live.value = true
  } catch (e) {
    urlError.value = e.message
  } finally {
    saving.value = false
  }
}

// Se corta al salir de la pestaña para no gastar datos del hotspot.
const live = ref(true)
const streamKey = ref(0)
const streamFailed = ref(false)
onActivated(() => {
  streamKey.value++
  streamFailed.value = false
})
onDeactivated(() => {
  streamKey.value++
})
const visible = ref(true)
onActivated(() => (visible.value = true))
onDeactivated(() => (visible.value = false))

const snapshot = ref('')
const snapshotMs = ref(null)
const snapshotError = ref('')
async function backendSnapshot() {
  snapshotError.value = ''
  try {
    const res = await fetch(`/api/camera/snapshot?t=${Date.now()}`)
    if (!res.ok) {
      const data = await res.json().catch(() => ({}))
      throw new Error(data.error || `Error ${res.status}`)
    }
    snapshotMs.value = res.headers.get('X-Capture-Ms')
    if (snapshot.value) URL.revokeObjectURL(snapshot.value)
    snapshot.value = URL.createObjectURL(await res.blob())
  } catch (e) {
    snapshotError.value = e.message
  }
}

const prompt = ref('')
const describing = ref(false)
const vlmError = ref('')
const answer = ref(null)
const promptExamples = [
  '¿Hay algún obstáculo delante?',
  '¿De qué color es el objeto más cercano?',
  'Cuenta cuántas personas ves',
  '¿Hay una puerta abierta?'
]
async function describe() {
  describing.value = true
  vlmError.value = ''
  try {
    answer.value = await api('/vision/describe', { method: 'POST', body: { prompt: prompt.value.trim() || null } })
  } catch (e) {
    vlmError.value = e.message
  } finally {
    describing.value = false
  }
}
</script>

<template>
  <div class="grid-2">
    <section class="card">
      <h2>Cámara del celular</h2>
      <p class="muted small">
        Con IP Webcam basta la dirección que muestra la app (ej: http://192.168.43.120:8080).
      </p>
      <div class="row">
        <input v-model="url" type="text" placeholder="http://IP_DEL_CELULAR:8080" @keyup.enter="save" />
        <button :disabled="saving" @click="save">Guardar</button>
      </div>
      <p v-if="urlError" class="error">{{ urlError }}</p>
      <p v-if="store.camera.configured" class="muted small">
        Vídeo: {{ store.camera.streamUrl }} · Foto: {{ store.camera.snapshotUrl }}
      </p>

      <div class="frame" style="margin-top: 10px">
        <img
          v-if="store.camera.configured && live && visible && !streamFailed"
          :key="streamKey"
          :src="store.camera.streamUrl"
          alt="Cámara en directo"
          @error="streamFailed = true"
        />
        <span v-else-if="!store.camera.configured">Configura la URL de la cámara.</span>
        <span v-else-if="streamFailed">
          El navegador no pudo abrir el vídeo. ¿La app está abierta y el PC en la misma red que el celular?
        </span>
        <span v-else>Vídeo en pausa.</span>
      </div>
      <div class="row" style="margin-top: 8px">
        <button class="secondary" @click="live = !live; streamFailed = false; streamKey++">
          {{ live ? 'Pausar vídeo' : 'Reanudar vídeo' }}
        </button>
        <button class="secondary" :disabled="!store.camera.configured" @click="backendSnapshot">
          Probar foto desde el backend
        </button>
      </div>
      <p v-if="snapshotError" class="error">{{ snapshotError }}</p>
      <div v-if="snapshot" style="margin-top: 8px">
        <p class="ok-text small">El backend capturó la foto en {{ snapshotMs }} ms: el VLM y el VLA podrán ver.</p>
        <img :src="snapshot" alt="Foto capturada por el backend" class="thumb" />
      </div>
    </section>

    <section class="card">
      <h2>¿Qué ve el carrito? (VLM)</h2>
      <p class="muted small">
        Captura una foto y se la pasa al modelo de visión de OpenRouter. Cada clic gasta una petición
        del plan gratuito.
      </p>
      <div class="row">
        <input v-model="prompt" type="text" maxlength="500"
               placeholder="Pregunta opcional (vacío = describir el entorno)" @keyup.enter="describe" />
        <button :disabled="describing || !store.camera.configured" @click="describe">
          {{ describing ? 'Mirando...' : 'Describir' }}
        </button>
      </div>
      <div class="chips">
        <button v-for="ex in promptExamples" :key="ex" class="chip" @click="prompt = ex">{{ ex }}</button>
      </div>
      <p v-if="vlmError" class="error">{{ vlmError }}</p>
      <div v-if="answer" class="answer">
        <img :src="answer.image" alt="Fotograma analizado" class="thumb" />
        <p class="description">{{ answer.description }}</p>
        <p class="muted small">
          Modelo: {{ answer.model }} · captura {{ answer.captureMs }} ms · VLM {{ answer.vlmMs }} ms
        </p>
      </div>
    </section>
  </div>
</template>

<style scoped>
.thumb {
  max-width: 100%;
  border-radius: 8px;
  display: block;
}
.answer {
  margin-top: 14px;
  display: grid;
  gap: 8px;
}
.description {
  font-size: 1.02rem;
  line-height: 1.45;
  margin: 0;
}
</style>
