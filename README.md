# Carrito ESP32 con micro-ROS, Spring Boot, Vue, LLM, VLM y VLA (OmniVLA-edge)

Un carrito de dos ruedas con ESP32 que se controla desde una interfaz web, de tres formas:

1. **LLM**: órdenes en lenguaje natural ("avanza 50 cm y gira a la derecha") → plan de pasos.
2. **VLM**: "¿qué ve el carrito?" con la cámara de un celular montada en el carro.
3. **VLA**: "ve hacia la silla roja" → OmniVLA-edge mira la cámara, decide la trayectoria y el
   carro la sigue en lazo cerrado hasta llegar.

```
                                  ┌──────────────── Docker (tu laptop) ─────────────────┐
 Navegador ──► frontend (Vue+nginx) :5173                                               │
                  │ /api                                                                │
                  ▼                                                                     │
               backend (Spring Boot) :8080 ──► Groq (LLM)      ──► OpenRouter (VLM)     │
                  │   │   │                    MongoDB Atlas (historial)                │
                  │   │   └──► omnivla (Python + GPU) :8003   OmniVLA-edge             │
                  │   └──────► cámara del celular (IP Webcam, /shot.jpg)               │
                  ▼                                                                     │
               ros-bridge (Python + rclpy) :8000 ── /cmd_vel 10 Hz ──► micro-ROS agent :8888/udp
                                                                                        │
                                  └────────────────────────────────────────────────────┘
                                                        WiFi (hotspot) ▼
                                                     ESP32 + L298N + motores (+ HC-SR04)
```

El navegador muestra el vídeo directamente desde el celular. El backend captura fotos sueltas
para el VLM y para OmniVLA. Ningún modelo habla con el carro: todo pasa por validaciones en
Spring y en el puente ROS, y el failsafe de 1 s del ESP32 sigue activo.

## Carpetas

| Carpeta | Qué es |
|---|---|
| `backend/` | Spring Boot 3.5 (Java 17), un solo proyecto. Paquetes: `motion` (LLM y control manual), `camera`, `vision` (VLM), `vla` (lazo de OmniVLA), `history` (DAO de MongoDB), `diagnostics`, `bridge` |
| `frontend/` | Vue 3 + Vite. Pestañas: Control, Cámara + VLM, VLA, Historial, Diagnóstico |
| `ros-bridge/` | Python + rclpy + FastAPI. Publica `/cmd_vel`; planes por pasos, conducción directa con caducidad y freno por HC-SR04 |
| `omnivla/` | Inferencia de OmniVLA-edge (PyTorch, GPU) |
| `firmware/` | Variante **opcional** de tu sketch con el HC-SR04 (tu `carrito_debug.ino` no cambia) |

## 1. Requisitos (Windows)

- Docker Desktop con backend WSL2.
- Driver NVIDIA actualizado en Windows (no hace falta instalar CUDA). Comprueba que Docker ve la GPU:

  ```powershell
  docker run --rm --gpus all nvidia/cuda:12.1.0-base-ubuntu22.04 nvidia-smi
  ```

  Debe aparecer la tabla con tu RTX 3050. Si no tienes GPU, mira el paso 4.
- Regla de entrada en el firewall de Windows para **UDP 8888** (la que ya usabas para el agente).

## 2. Configurar el `.env`

```powershell
copy .env.example .env
```

Rellena `LLM_API_KEY` (Groq) y `OPENROUTER_API_KEY`. Escribe los valores sin comillas.

### MongoDB Atlas (historial)

1. En Atlas, crea un clúster gratuito (M0).
2. *Database Access*: crea un usuario con contraseña (rol *Read and write to any database*).
3. *Network Access*: añade la IP pública de tu conexión. Con el hotspot esa IP cambia; para la
   demo puedes permitir `0.0.0.0/0`, sabiendo que entonces solo te protege la contraseña.
4. *Connect* > *Drivers*: copia la URI `mongodb+srv://...`, cambia `<password>` y pégala en `MONGODB_URI`.

No compartas la URI en ningún chat: lleva la contraseña. Si `MONGODB_URI` está vacío, el
historial se guarda en memoria y todo lo demás funciona igual.

## 3. Red

- La laptop y el ESP32 se conectan al **hotspot de un celular**. El **otro celular** (la cámara,
  con IP Webcam) se conecta al mismo hotspot.
- En el sketch, `agent_ip` = IPv4 de la laptop en esa red (`ipconfig` > adaptador Wi-Fi). Cambia
  en cada sesión.
- IP Webcam: *Iniciar servidor*. La app muestra algo como `http://192.168.43.120:8080`. Esa URL
  se pega en la pestaña Cámara. Mantén la app en primer plano y la pantalla encendida.

## 4. Arrancar

```powershell
docker compose up -d --build
docker compose logs -f omnivla     # la primera vez: espera "OmniVLA-edge listo en cuda:0"
```

Abre <http://localhost:5173>.

- La **primera** construcción descarga varios GB (imagen de PyTorch con CUDA y la de ROS 2).
  Hazla con WiFi estable, no con los datos del celular.
- Los pesos de OmniVLA-edge y de CLIP se descargan en el primer arranque al volumen
  `omnivla-models`. Las siguientes veces arranca sin descargar.
- Sin GPU: `docker compose -f docker-compose.yml -f docker-compose.cpu.yml up -d --build`.
- Sin carro (probar la interfaz): pon `SIMULATION=1` en el `.env` y ejecuta `docker compose up -d`.
- Tras cambiar el `.env`: `docker compose up -d` (recrea los contenedores afectados).

## 5. Probar por capas (pestaña Diagnóstico)

Prueba en este orden. Si algo falla, el problema está en esa capa:

1. **Puente ROS** responde y la **ESP32** aparece *conectada*. Si no: monitor serie del ESP32,
   `agent_ip`, firewall y misma red.
2. **Mover 15°**: el carro gira un poco.
3. **Foto desde el backend**: el contenedor llega a la cámara del celular.
4. **Probar LLM (sin mover)**: la clave de Groq funciona.
5. **OmniVLA** en `ready` con la GPU detectada. Después, en la pestaña VLA, usa **Probar sin
   mover**: hace una inferencia y muestra la trayectoria sin mover el carro.

## 6. Calibración (imprescindible)

Sin encoders, la distancia se calcula como tiempo = distancia / velocidad:

1. En Control, avanza 100 cm y mide con cinta lo que avanzó de verdad.
2. `CM_PER_SEC = CM_PER_SEC_actual × real / 100`. Lo mismo para girar 90°: `DEG_PER_SEC`.
3. Cambia los valores en el `.env` y ejecuta `docker compose up -d`. Repite 2 o 3 veces con la
   batería cargada.

## 7. VLA con OmniVLA-edge: cómo funciona y cómo afinarlo

**Por qué OmniVLA-edge y no el OmniVLA completo.** El completo parte de OpenVLA (~8 B
parámetros) y no cabe con holgura en 6 GB de VRAM, ni siquiera cuantizado. OmniVLA-edge (~50 M
parámetros, basado en ViNT) es la variante que los autores publicaron para robots pequeños. En
tu RTX 3050 debería usar menos de 1 GB y tardar decenas de milisegundos por inferencia (en
CPU lo medí en ~0,2-0,3 s). La pestaña Diagnóstico muestra la VRAM real y cada iteración su tiempo.

**El lazo** (Spring, `vla/VlaService.java`):

1. El LLM traduce "acércate a la silla roja" a la frase en inglés que espera OmniVLA (`red chair`).
2. El backend captura una foto. OmniVLA-edge recibe esa foto (más las 5 anteriores como contexto)
   y la frase, y devuelve 8 waypoints en metros.
3. Se persigue uno de los waypoints (`waypointIndex`, 4 por defecto):
   - **Modo paso** (por defecto, robusto con WiFi lento): gira hacia el waypoint (8°-45°), avanza
     hasta 30 cm, se detiene, espera `settleMs` y vuelve a mirar.
   - **Modo continuo** (más fluido): velocidad proporcional al ángulo, recalculada cada ~300 ms.
     Si deja de llegar la orden (`continuousTtlMs`), el puente detiene el carro.
4. **Llegada**: cuando OmniVLA deja de proponer movimiento 2 veces seguidas, o el HC-SR04 ve algo
   cerca, el backend pregunta **una sola vez** al VLM si el objetivo está delante.

Las iteraciones no gastan peticiones de OpenRouter, solo la confirmación final.

**Afinar** (pestaña VLA > Ajustes; los cambios se aplican en la siguiente ejecución):

| Síntoma | Ajuste |
|---|---|
| Avanza muy poco o se queda corto | sube `waypointScale` (1,5-2) o `waypointIndex` (6-7) |
| Se pasa o choca | baja `waypointScale` o `maxForwardCm` |
| Oscila a izquierda y derecha | sube `minTurnDeg`; calibra `DEG_PER_SEC` |
| Dice que llegó estando lejos | sube `stopPatience` o baja `minForwardCm` |
| Fotos movidas o borrosas | sube `settleMs` (800-1000) |

**Limitaciones honestas**

- OmniVLA-edge no se entrenó con este carro ni con una cámara de celular a pocos centímetros del
  suelo. Funciona mejor con objetos grandes y bien visibles, y con la cámara mirando al frente y
  algo elevada. Espera tener que calibrar.
- Las instrucciones deben describir el objetivo ("ve a la puerta", "acércate a la botella azul").
  Si el LLM no traduce bien, escribe el objetivo en inglés en el campo opcional.
- Sin encoders, cada tramo es aproximado. El lazo cerrado lo corrige, pero no hay odometría.

## 8. Desarrollo en el IDE

- **Backend en IntelliJ**: abre `backend/` como proyecto Maven y ejecuta `CarritoApplication`. Lee
  el `.env` de la raíz automáticamente. Antes, detén el contenedor para liberar el puerto:
  `docker compose stop backend frontend`. Los demás contenedores siguen en marcha.
- **Frontend**: `cd frontend`, `npm install` y `npm run dev` (<http://localhost:5173>; reenvía
  `/api` a `localhost:8080`).

## 9. Pruebas

```powershell
cd backend;    mvn test          # validador, planificador del VLA, cámara, lazo del VLA y contexto de Spring
cd ros-bridge; pip install fastapi uvicorn httpx pytest; pytest -q
cd omnivla;    pytest -q         # necesita torch, openai-clip y efficientnet_pytorch (pesos aleatorios, sin descargas)
```

## 10. Problemas típicos

| Síntoma | Qué revisar |
|---|---|
| ESP32 "no conectado" | Monitor serie: ¿WiFi OK? ¿"Agente detectado"? `agent_ip` correcta, regla UDP 8888 |
| `Failed status on line N: 1` en el ESP32 | IP del agente equivocada |
| "No se pudo leer la cámara" | App abierta y en primer plano, mismo hotspot, URL correcta |
| El vídeo se ve, pero el backend no captura | La red de Docker no llega al celular; reinicia Docker Desktop; comprueba que el hotspot no use 172.30.x |
| OmniVLA en `error` | `docker compose logs omnivla`: descarga de pesos (internet) o GPU no visible (paso 1) |
| 409 "El VLA está controlando el carro" | Detén el VLA o pulsa PARAR TODO |
| LLM 401/404/429 | Clave, nombre del modelo o límite gratuito de Groq |
| OpenRouter 429 | Límite del plan gratuito: espera o usa otro modelo |
| MongoDB "No se pudo conectar" | URI, usuario y Network Access en Atlas (la IP del hotspot cambia) |

## Seguridad

- Las claves solo viven en `.env`, que no se sube a Git. El frontend nunca las ve:
  `/api/config` no las devuelve.
- Si alguna clave se compartió por chat o en un archivo, revócala y crea otra en el panel del
  proveedor.
- En los planes gratuitos, el proveedor puede usar lo que envías. No apuntes la cámara a personas
  ni a documentos.
- **PARAR TODO** (o la tecla Esc) detiene el VLA y el carro. El failsafe de 1 s del ESP32 lo para
  aunque se caiga todo lo demás.
