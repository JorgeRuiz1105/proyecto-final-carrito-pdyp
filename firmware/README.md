# Firmware del ESP32

## `carrito_robusto/` (recomendado)

Mismo control de motores que tu `carrito_debug.ino` (pines, PWM, `MIN_DUTY`, mezcla diferencial y
failsafe de 1 s, línea a línea). Cambia solo la conexión con el agente:

1. **Corrige la espera del agente.** `rmw_uros_ping_agent()` devuelve `RMW_RET_OK` (= 0) cuando el
   agente responde. Por eso `while (!rmw_uros_ping_agent(...))` seguía esperando justamente cuando
   el agente estaba disponible, y solo salía tras un ping fallido. De ahí el
   "Esperando agente micro-ROS..." eterno con todo bien configurado.
2. **Reconexión automática.** Comprueba el agente cada segundo. Si lo pierde (WiFi, reinicio del
   contenedor, `docker compose up`), para los motores y vuelve a crear la conexión sola.
3. **`/cmd_vel` en best effort.** El puente lo publica a 10 Hz, así que perder un mensaje no importa.
   Con "reliable" sobre WiFi, el flujo puede atascarse y el carro deja de recibir órdenes aunque
   todo parezca conectado.
4. **HC-SR04 en `/distance_cm`** (10 Hz). Sirve para el freno por obstáculo y como latido: si deja
   de llegar, el puente marca el ESP32 como colgado. Sin sensor, pon `USE_HCSR04 0`.

Copia `ssid`, `password` y `agent_ip` de tu sketch al principio del archivo.

LED: parpadea = buscando agente; fijo = conectado.

Monitor serie: la línea `DBG` muestra el estado, el número de comandos recibidos (`cmds`) y la
distancia. Si `cmds` no aumenta, no llegan mensajes. `CMD recibido` solo se imprime cuando la orden
no es cero.

No pude compilarlo en mi entorno (no tengo el toolchain del ESP32). Usa las APIs de
`micro_ros_arduino` de tu sketch y del ejemplo oficial de reconexión.

## `carrito_debug.ino` (tu sketch)

Sigue sirviendo, pero tiene el defecto del punto 1 y no se reconecta.
