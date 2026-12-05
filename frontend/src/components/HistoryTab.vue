<script setup>
import { ref, onActivated } from 'vue'
import { api } from '../api.js'

const type = ref('')
const entries = ref([])
const info = ref(null)
const error = ref('')
const loading = ref(false)
const expanded = ref(null)

const typeLabels = { MOTION: 'LLM', MANUAL: 'Manual', VISION: 'VLM', VLA: 'VLA' }

async function load() {
  loading.value = true
  error.value = ''
  try {
    const query = type.value ? `?type=${type.value}&limit=100` : '?limit=100'
    const [list, meta] = await Promise.all([api(`/history${query}`), api('/history/info')])
    entries.value = list
    info.value = meta
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}

async function clearAll() {
  if (!window.confirm('¿Borrar todo el historial?')) return
  try {
    await api('/history', { method: 'DELETE' })
    await load()
  } catch (e) {
    error.value = e.message
  }
}

function when(iso) {
  return new Date(iso).toLocaleString('es-CO', { dateStyle: 'short', timeStyle: 'medium' })
}

onActivated(load)
</script>

<template>
  <section class="card">
    <div class="row" style="justify-content: space-between">
      <div>
        <h2>Historial</h2>
        <p v-if="info" class="muted small">
          Guardado en
          <strong>{{ info.backend === 'mongodb' ? 'MongoDB Atlas' : 'memoria (se pierde al reiniciar)' }}</strong>
          <span v-if="info.count >= 0"> · {{ info.count }} registros</span>
          <span v-if="!info.health.ok" class="bad-text"> · {{ info.health.message }}</span>
        </p>
      </div>
      <div class="row">
        <select v-model="type" @change="load">
          <option value="">Todo</option>
          <option value="MOTION">Órdenes al LLM</option>
          <option value="MANUAL">Manual</option>
          <option value="VISION">VLM</option>
          <option value="VLA">VLA</option>
        </select>
        <button class="secondary" :disabled="loading" @click="load">Actualizar</button>
        <button class="secondary" @click="clearAll">Borrar</button>
      </div>
    </div>
    <p v-if="error" class="error">{{ error }}</p>

    <table v-if="entries.length" class="table">
      <thead>
        <tr><th>Fecha</th><th>Tipo</th><th>Entrada</th><th>Resultado</th></tr>
      </thead>
      <tbody>
        <template v-for="e in entries" :key="e.id">
          <tr class="clickable" @click="expanded = expanded === e.id ? null : e.id">
            <td class="nowrap">{{ when(e.createdAt) }}</td>
            <td><span class="tag" :class="e.type">{{ typeLabels[e.type] || e.type }}</span></td>
            <td>{{ e.input }}</td>
            <td :class="e.success ? '' : 'bad-text'">{{ e.summary }}</td>
          </tr>
          <tr v-if="expanded === e.id">
            <td colspan="4"><pre>{{ JSON.stringify(e.details, null, 2) }}</pre></td>
          </tr>
        </template>
      </tbody>
    </table>
    <p v-else-if="!loading" class="muted">Sin registros todavía.</p>
  </section>
</template>

<style scoped>
.table {
  width: 100%;
  border-collapse: collapse;
  margin-top: 12px;
  font-size: 0.9rem;
}
th,
td {
  text-align: left;
  padding: 8px;
  border-bottom: 1px solid var(--line);
  vertical-align: top;
}
th {
  color: var(--muted);
  font-weight: 600;
}
.clickable {
  cursor: pointer;
}
.clickable:hover {
  background: #f7f8fb;
}
.nowrap {
  white-space: nowrap;
}
.tag {
  font-size: 0.75rem;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent);
  font-weight: 600;
}
.tag.VLA {
  background: #f3e8fd;
  color: #7b2cbf;
}
.tag.VISION {
  background: #e6f6ec;
  color: var(--ok);
}
.tag.MANUAL {
  background: #eef0f4;
  color: var(--muted);
}
pre {
  margin: 0;
  max-height: 300px;
  overflow: auto;
  font-size: 0.8rem;
  background: #f7f8fb;
  padding: 8px;
  border-radius: 6px;
}
</style>
