export async function api(path, { method = 'GET', body } = {}) {
  const options = { method, headers: {} }
  if (body !== undefined) {
    options.headers['Content-Type'] = 'application/json'
    options.body = JSON.stringify(body)
  }
  let res
  try {
    res = await fetch(`/api${path}`, options)
  } catch {
    throw new Error('No se pudo contactar con el backend. ¿Está en marcha?')
  }
  const data = await res.json().catch(() => ({}))
  if (!res.ok) throw new Error(data.error || `Error ${res.status}`)
  return data
}

export const actionLabels = {
  forward: 'avanzar',
  backward: 'retroceder',
  left: 'girar a la izquierda',
  right: 'girar a la derecha',
  stop: 'parar'
}

export function describeStep(step) {
  const unit = step.action === 'forward' || step.action === 'backward' ? ' cm' : step.action === 'stop' ? '' : '°'
  return `${actionLabels[step.action] || step.action}${step.action === 'stop' ? '' : ' ' + step.value + unit}`
}
