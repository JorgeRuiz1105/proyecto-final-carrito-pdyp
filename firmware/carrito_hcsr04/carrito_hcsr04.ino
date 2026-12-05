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

// true = al arrancar, cada motor gira 1,5 s (ruedas en el aire)
#define TEST_MOTORES_AL_ARRANQUE true

#define DEBUG_INTERVALO_MS 1000

char ssid[] = "iPhone Asdrubal ";
char password[] = "Solofutbol22";
char agent_ip[] = "172.20.10.12";   // IPv4 del PC (ipconfig)
size_t agent_port = 8888;

#define LED_PIN 2
#define PIN_LEFT_FORWARD 25
#define PIN_LEFT_BACKWARD 26
#define PIN_RIGHT_FORWARD 27
#define PIN_RIGHT_BACKWARD 32

#define PIN_TRIG 18
#define PIN_ECHO 19
#define DIST_PERIODO_MS 100
#define DIST_TIMEOUT_US 25000UL   // ~4 m; sin eco = fuera de rango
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

rclc_executor_t executor;
rclc_support_t support;
rcl_node_t node;
rcl_subscription_t subscriber;
geometry_msgs__msg__Twist twist_msg;
unsigned long last_cmd_ms = 0;

rcl_publisher_t dist_pub;
std_msgs__msg__Float32 dist_msg;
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

#define RCCHECK(fn) { \
    rcl_ret_t temp_rc = fn; \
    if ((temp_rc != RCL_RET_OK)) { \
        stopMotors(); \
        Serial.printf("Failed status on line %d: %d. Aborting.\n", __LINE__, (int)temp_rc); \
        while (1) { delay(100); } \
    } \
}
#define RCSOFTCHECK(fn) { rcl_ret_t temp_rc = fn; (void)temp_rc; }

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
  return us / 58.0f;   // ida y vuelta a ~343 m/s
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
  Serial.printf("TEST: HC-SR04 = %.1f cm\n", readDistanceCm());
  Serial.println("=== FIN DEL TEST ===");
}

void cmd_vel_callback(const void *msg_in) {
  const geometry_msgs__msg__Twist *msg = (const geometry_msgs__msg__Twist *)msg_in;
  twist_msg = *msg;
  last_cmd_ms = millis();

  digitalWrite(LED_PIN, !digitalRead(LED_PIN));
  Serial.printf("CMD recibido: linear.x=%.2f angular.z=%.2f\n",
                (float)msg->linear.x, (float)msg->angular.z);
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
  Serial.print("WiFi OK. IP del ESP32: ");
  Serial.println(WiFi.localIP());
  Serial.printf("Agente configurado en %s:%u\n", agent_ip, (unsigned)agent_port);

  Serial.println("Esperando agente micro-ROS...");
  while (!rmw_uros_ping_agent(1000, 1)) {
    digitalWrite(LED_PIN, !digitalRead(LED_PIN));
    delay(100);
  }
  Serial.println("Agente detectado!");

  rcl_allocator_t allocator = rcl_get_default_allocator();
  RCCHECK(rclc_support_init(&support, 0, NULL, &allocator));
  RCCHECK(rclc_node_init_default(&node, "esp32_robot", "", &support));

  RCCHECK(rclc_subscription_init_default(
    &subscriber,
    &node,
    ROSIDL_GET_MSG_TYPE_SUPPORT(geometry_msgs, msg, Twist),
    "/cmd_vel"));

  // best effort: no bloquea el loop
  RCCHECK(rclc_publisher_init_best_effort(
    &dist_pub,
    &node,
    ROSIDL_GET_MSG_TYPE_SUPPORT(std_msgs, msg, Float32),
    "/distance_cm"));

  RCCHECK(rclc_executor_init(&executor, &support.context, 1, &allocator));
  RCCHECK(rclc_executor_add_subscription(&executor, &subscriber, &twist_msg, &cmd_vel_callback, ON_NEW_DATA));

  Serial.println("Setup completo!");
}

void loop() {
  rclc_executor_spin_some(&executor, RCL_MS_TO_NS(10));

  static unsigned long last_dist = 0;
  if (millis() - last_dist >= DIST_PERIODO_MS) {
    last_dist = millis();
    last_distance_cm = readDistanceCm();
    dist_msg.data = last_distance_cm;
    RCSOFTCHECK(rcl_publish(&dist_pub, &dist_msg, NULL));
  }

  // Failsafe: sin comandos recientes, detener
  static bool prev_timeout = true;
  bool timeout = (millis() - last_cmd_ms > CMD_TIMEOUT_MS);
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
    Serial.printf("DBG left=%.2f right=%.2f dutyL=%lu dutyR=%lu ultimoCmd=%lums timeout=%d dist=%.1fcm\n",
                  left, right,
                  (unsigned long)velToDuty(left), (unsigned long)velToDuty(right),
                  millis() - last_cmd_ms, (int)timeout, last_distance_cm);
  }

  delay(10);
}
