import { reactive } from 'vue'
import { api } from './api.js'

export const store = reactive({
  camera: { input: '', streamUrl: '', snapshotUrl: '', kind: 'none', configured: false },
  diagnostics: null,
  diagnosticsError: ''
})

export async function loadCamera() {
  try {
    let camera = await api('/camera')
    const saved = localStorage.getItem('camUrl')
    // El backend olvida la URL al reiniciar
    if (!camera.configured && saved) camera = await api('/camera', { method: 'PUT', body: { url: saved } })
    store.camera = camera
  } catch (e) {
    store.diagnosticsError = e.message
  }
}

export async function saveCamera(url) {
  const camera = await api('/camera', { method: 'PUT', body: { url } })
  store.camera = camera
  if (camera.configured) localStorage.setItem('camUrl', camera.input)
  else localStorage.removeItem('camUrl')
  refreshDiagnostics()
  return camera
}

export async function refreshDiagnostics() {
  try {
    store.diagnostics = await api('/diagnostics')
    store.diagnosticsError = ''
  } catch (e) {
    store.diagnosticsError = e.message
  }
}
