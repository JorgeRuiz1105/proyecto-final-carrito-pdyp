// HC-SR04: VCC->VIN, TRIG->GPIO18, ECHO->GPIO19 (divisor 1k/2k), GND común.
#include <Arduino.h>
#include <WiFi.h>
#include <micro_ros_arduino.h>
#include <rcl/rcl.h>
#include <rclc/rclc.h>
#include <rclc/executor.h>
#include <rmw_microros/rmw_microros.h>
#include <geometry_msgs/msg/twist.h>
#include <std_msgs/msg/float32.h>
#include <driver/ledc.h>

#define TEST_MOTORES_AL_ARRANQUE true   // cada motor gira 1,5 s al arrancar (ruedas en el aire)
#define USE_HCSR04 1   // 0 = sin sensor
#define DEBUG_INTERVALO_MS 1000

char ssid[] = "";
char password[] = "";
char agent_ip[] = "";   // IPv4 del PC (ipconfig)
size_t agent_port = 8888;

#define LED_PIN 2
#define PIN_LEFT_FORWARD 25
#define PIN_LEFT_BACKWARD 26
#define PIN_RIGHT_FORWARD 27
#define PIN_RIGHT_BACKWARD 32

#define PIN_TRIG 18
#define PIN_ECHO 19
#define DIST_PERIODO_MS 100
#define DIST_TIMEOUT_US 25000UL
#define DIST_FUERA_DE_RANGO 400.0f

#define PWM_LEFT_FORWARD LEDC_CHANNEL_0
#define PWM_LEFT_BACKWARD LEDC_CHANNEL_1
#define PWM_RIGHT_FORWARD LEDC_CHANNEL_2
#define PWM_RIGHT_BACKWARD LEDC_CHANNEL_3

#define PWM_FREQUENCY 5000
#define PWM_RESOLUTION LEDC_TIMER_10_BIT
#define PWM_TIMER LEDC_TIMER_0
#define PWM_MAX 1023

#define MIN_DUTY 0.40f
#define DEADBAND 0.05f
#define CMD_TIMEOUT_MS 1000

#define PING_CONECTADO_MS 1000
#define PING_ESPERANDO_MS 500

enum EstadoAgente { ESPERANDO_AGENTE, AGENTE_DISPONIBLE, CONECTADO, DESCONECTADO };
EstadoAgente estado = ESPERANDO_AGENTE;

rclc_executor_t executor;
rclc_support_t support;
rcl_allocator_t allocator;
rcl_node_t node;
rcl_subscription_t subscriber;
geometry_msgs__msg__Twist twist_msg;
rcl_publisher_t dist_pub;
std_msgs__msg__Float32 dist_msg;

unsigned long last_cmd_ms = 0;
unsigned long cmd_count = 0;
float last_distance_cm = -1.0f;

uint32_t velToDuty(float v) {
  float a = fabsf(v);
  if (a < DEADBAND) return 0;
  float d = MIN_DUTY + (1.0f - MIN_DUTY) * a;
  return (uint32_t)(d * PWM_MAX);
}

void setMotor(ledc_channel_t fwd, ledc_channel_t back, float v) {
  uint32_t duty = velToDuty(v);
  ledc_set_duty(LEDC_LOW_SPEED_MODE, fwd,  v > 0 ? duty : 0);
  ledc_set_duty(LEDC_LOW_SPEED_MODE, back, v < 0 ? duty : 0);
  ledc_update_duty(LEDC_LOW_SPEED_MODE, fwd);
  ledc_update_duty(LEDC_LOW_SPEED_MODE, back);
}

void stopMotors() {
  setMotor(PWM_LEFT_FORWARD, PWM_LEFT_BACKWARD, 0);
  setMotor(PWM_RIGHT_FORWARD, PWM_RIGHT_BACKWARD, 0);
}

void setupPins() {
  pinMode(LED_PIN, OUTPUT);
  pinMode(PIN_TRIG, OUTPUT);
  pinMode(PIN_ECHO, INPUT);
  digitalWrite(PIN_TRIG, LOW);

  ledc_timer_config_t timer_conf = {
    .speed_mode = LEDC_LOW_SPEED_MODE,
    .duty_resolution = PWM_RESOLUTION,
    .timer_num = PWM_TIMER,
    .freq_hz = PWM_FREQUENCY,
    .clk_cfg = LEDC_AUTO_CLK
  };
  ledc_timer_config(&timer_conf);

  ledc_channel_config_t channel_conf[4] = {
    { .gpio_num = PIN_LEFT_FORWARD,   .speed_mode = LEDC_LOW_SPEED_MODE, .channel = PWM_LEFT_FORWARD,   .timer_sel = PWM_TIMER },
    { .gpio_num = PIN_LEFT_BACKWARD,  .speed_mode = LEDC_LOW_SPEED_MODE, .channel = PWM_LEFT_BACKWARD,  .timer_sel = PWM_TIMER },
    { .gpio_num = PIN_RIGHT_FORWARD,  .speed_mode = LEDC_LOW_SPEED_MODE, .channel = PWM_RIGHT_FORWARD,  .timer_sel = PWM_TIMER },
    { .gpio_num = PIN_RIGHT_BACKWARD, .speed_mode = LEDC_LOW_SPEED_MODE, .channel = PWM_RIGHT_BACKWARD, .timer_sel = PWM_TIMER }
  };

  for (int i = 0; i < 4; i++) {
    ledc_channel_config(&channel_conf[i]);
    ledc_set_duty(channel_conf[i].speed_mode, channel_conf[i].channel, 0);
    ledc_update_duty(channel_conf[i].speed_mode, channel_conf[i].channel);
  }
}

float readDistanceCm() {
  digitalWrite(PIN_TRIG, LOW);
  delayMicroseconds(2);
  digitalWrite(PIN_TRIG, HIGH);
  delayMicroseconds(10);
  digitalWrite(PIN_TRIG, LOW);
  unsigned long us = pulseIn(PIN_ECHO, HIGH, DIST_TIMEOUT_US);
  if (us == 0) return DIST_FUERA_DE_RANGO;
  return us / 58.0f;
}

void probar(const char *nombre, ledc_channel_t fwd, ledc_channel_t back, float v) {
  Serial.printf("TEST: %s\n", nombre);
  setMotor(fwd, back, v);
  delay(1500);
  stopMotors();
  delay(500);
}

void testMotores() {
  Serial.println("=== TEST DE MOTORES (ruedas en el aire) ===");
  probar("motor izquierdo ADELANTE", PWM_LEFT_FORWARD,  PWM_LEFT_BACKWARD,  1.0f);
  probar("motor izquierdo ATRAS",    PWM_LEFT_FORWARD,  PWM_LEFT_BACKWARD, -1.0f);
  probar("motor derecho ADELANTE",   PWM_RIGHT_FORWARD, PWM_RIGHT_BACKWARD, 1.0f);
  probar("motor derecho ATRAS",      PWM_RIGHT_FORWARD, PWM_RIGHT_BACKWARD, -1.0f);
#if USE_HCSR04
  Serial.printf("TEST: HC-SR04 = %.1f cm\n", readDistanceCm());
#endif
  Serial.println("=== FIN DEL TEST ===");
}

void cmd_vel_callback(const void *msg_in) {
  const geometry_msgs__msg__Twist *msg = (const geometry_msgs__msg__Twist *)msg_in;
  twist_msg = *msg;
  last_cmd_ms = millis();
  cmd_count++;
  if (msg->linear.x != 0.0 || msg->angular.z != 0.0) {
    Serial.printf("CMD recibido: linear.x=%.2f angular.z=%.2f\n",
                  (float)msg->linear.x, (float)msg->angular.z);
  }
}

// Un fallo devuelve false y se reintenta en vez de bloquear
#define RCRETRY(fn) { rcl_ret_t rc = (fn); if (rc != RCL_RET_OK) { \
    Serial.printf("Fallo en la linea %d (codigo %d): se reintentara\n", __LINE__, (int)rc); return false; } }

bool createEntities() {
  allocator = rcl_get_default_allocator();
  RCRETRY(rclc_support_init(&support, 0, NULL, &allocator));
  RCRETRY(rclc_node_init_default(&node, "esp32_robot", "", &support));
  // best effort: con reliable sobre WiFi el flujo puede atascarse
  RCRETRY(rclc_subscription_init_best_effort(
    &subscriber, &node, ROSIDL_GET_MSG_TYPE_SUPPORT(geometry_msgs, msg, Twist), "/cmd_vel"));
#if USE_HCSR04
  RCRETRY(rclc_publisher_init_best_effort(
    &dist_pub, &node, ROSIDL_GET_MSG_TYPE_SUPPORT(std_msgs, msg, Float32), "/distance_cm"));
#endif
  executor = rclc_executor_get_zero_initialized_executor();
  RCRETRY(rclc_executor_init(&executor, &support.context, 1, &allocator));
  RCRETRY(rclc_executor_add_subscription(&executor, &subscriber, &twist_msg, &cmd_vel_callback, ON_NEW_DATA));
  return true;
}

void destroyEntities() {
  // El agente ya no responde: no esperar confirmación de cada borrado
  rmw_context_t *rmw_context = rcl_context_get_rmw_context(&support.context);
  (void) rmw_uros_set_context_entity_destroy_session_timeout(rmw_context, 0);
#if USE_HCSR04
  (void) rcl_publisher_fini(&dist_pub, &node);
#endif
  (void) rcl_subscription_fini(&subscriber, &node);
  (void) rclc_executor_fini(&executor);
  (void) rcl_node_fini(&node);
  (void) rclc_support_fini(&support);
}

void setup() {
  Serial.begin(115200);
  delay(2000);
  Serial.println("Arrancando...");
  setupPins();
  if (TEST_MOTORES_AL_ARRANQUE) {
    testMotores();
  }
  Serial.println("Conectando WiFi...");
  set_microros_wifi_transports(ssid, password, agent_ip, agent_port);
  WiFi.setAutoReconnect(true);
  Serial.print("WiFi OK. IP del ESP32: ");
  Serial.println(WiFi.localIP());
  Serial.printf("Agente configurado en %s:%u\n", agent_ip, (unsigned)agent_port);
  Serial.println("Buscando agente micro-ROS...");
}

void loop() {
  static unsigned long last_ping = 0;
  unsigned long now = millis();

  switch (estado) {
    case ESPERANDO_AGENTE:
      if (now - last_ping >= PING_ESPERANDO_MS) {
        last_ping = now;
        digitalWrite(LED_PIN, !digitalRead(LED_PIN));   // parpadeo = buscando agente
        if (rmw_uros_ping_agent(100, 1) == RMW_RET_OK) {
          estado = AGENTE_DISPONIBLE;
        }
      }
      break;

    case AGENTE_DISPONIBLE:
      memset(&twist_msg, 0, sizeof(twist_msg));
      if (createEntities()) {
        estado = CONECTADO;
        digitalWrite(LED_PIN, HIGH);   // fijo = conectado
        Serial.println("Agente detectado: conectado a ROS 2");
      } else {
        destroyEntities();
        estado = ESPERANDO_AGENTE;
      }
      break;

    case CONECTADO:
      if (now - last_ping >= PING_CONECTADO_MS) {
        last_ping = now;
        if (rmw_uros_ping_agent(100, 3) != RMW_RET_OK) {
          estado = DESCONECTADO;
          break;
        }
      }
      rclc_executor_spin_some(&executor, RCL_MS_TO_NS(10));
#if USE_HCSR04
      {
        static unsigned long last_dist = 0;
        if (now - last_dist >= DIST_PERIODO_MS) {
          last_dist = now;
          last_distance_cm = readDistanceCm();
          dist_msg.data = last_distance_cm;
          (void) rcl_publish(&dist_pub, &dist_msg, NULL);
        }
      }
#endif
      break;

    case DESCONECTADO:
      stopMotors();
      Serial.println("Agente perdido: motores parados, reconectando...");
      destroyEntities();
      digitalWrite(LED_PIN, LOW);
      estado = ESPERANDO_AGENTE;
      break;
  }

  static bool prev_timeout = true;
  bool timeout = (estado != CONECTADO) || (millis() - last_cmd_ms > CMD_TIMEOUT_MS);
  if (timeout != prev_timeout) {
    Serial.println(timeout ? "FAILSAFE: sin comandos, motores detenidos"
                           : "Comandos recibidos de nuevo");
    prev_timeout = timeout;
  }

  float linear = 0.0f;
  float angular = 0.0f;
  if (!timeout) {
    linear = (float)constrain(twist_msg.linear.x, -1.0, 1.0);
    angular = (float)constrain(twist_msg.angular.z, -1.0, 1.0);
  }

  float left = linear - angular;
  float right = linear + angular;
  float m = fmaxf(fabsf(left), fabsf(right));
  if (m > 1.0f) {
    left /= m;
    right /= m;
  }

  setMotor(PWM_LEFT_FORWARD, PWM_LEFT_BACKWARD, left);
  setMotor(PWM_RIGHT_FORWARD, PWM_RIGHT_BACKWARD, right);

  static unsigned long last_dbg = 0;
  if (millis() - last_dbg >= DEBUG_INTERVALO_MS) {
    last_dbg = millis();
    static const char *nombres[] = {"ESPERANDO", "DISPONIBLE", "CONECTADO", "DESCONECTADO"};
    Serial.printf("DBG estado=%s wifi=%d cmds=%lu ultimoCmd=%lums left=%.2f right=%.2f dist=%.1fcm\n",
                  nombres[estado], (int)(WiFi.status() == WL_CONNECTED), cmd_count,
                  millis() - last_cmd_ms, left, right, last_distance_cm);
  }

  delay(10);
}
