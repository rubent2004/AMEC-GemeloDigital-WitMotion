// amec_gemelo: firmware del proyecto Gemelo Digital (Avanzado II, S46).
//
// Cadena completa:
//   brazalete BWT901CL --Bluetooth SPP--> ESP32 --UDP :5005--> PC (CoppeliaSim)
//                                          ^
//                    panel web (puerto 80) + WebSocket :81 (supervisión)
//
// 1. El brazalete envía ángulos (roll, pitch, yaw). Al conectarse, el ESP32
//    promedia la postura de la muñeca durante ~1 s y la toma como NEUTRA.
//      pitch (muñeca hacia adelante/atrás) -> v = avance [m/s]
//      roll  (muñeca a la izquierda/derecha) -> w = giro [rad/s]
// 2. El ESP32 es la ÚNICA fuente de verdad: convierte (v, w) en velocidad de
//    cada rueda (cinemática diferencial, la misma de la guía de CoppeliaSim) y
//    mueve los motores con el L298N.
// 3. Cada 50 ms (20 Hz) le cuenta al gemelo qué velocidades mandó a las ruedas:
//      {"seq":1,"t_ms":12345,"wL":4.545,"wR":4.545,"v":0.15,"w":0.0}
//    Destino: la IP indicada con "twin"; si nadie la indicó, se envía por
//    BROADCAST a toda la red local (CoppeliaSim lo recibe sin configurar nada).
// 4. Órdenes por WebSocket (panel web) o por el Monitor Serie:
//      {"cmd":"twin","ip":"192.168.1.50","port":5005}   |  serie: twin 192.168.1.50
//      {"cmd":"cal"}  recalibrar el neutro            |  serie: cal
//      {"cmd":"stop"} detener hasta volver a neutro   |  serie: stop
// 5. Seguridad (watchdog): si pasan 500 ms sin tramas del brazalete, el robot
//    se detiene solo. Tras un stop o una reconexión hay que volver a neutro.
//
// Bibliotecas (Gestor de bibliotecas del Arduino IDE):
//   - "WebSockets" de Markus Sattler, versión 2.7.2
//   - "ArduinoJson" de Benoit Blanchon, versión 7.x
// Placa: "ESP32 Dev Module" (paquete esp32 de Espressif, versión 3.3.x).
//
// Funciona con o sin motores conectados: sin motores solo verá el LED, el
// Monitor Serie (115200 baudios) y el gemelo moviéndose en CoppeliaSim.

#include <WiFi.h>
#include <WiFiUdp.h>
#include <WebServer.h>
#include <LittleFS.h>   // archivos de la página web en la memoria flash
#include <WebSocketsServer.h>
#include <ArduinoJson.h>
#include <BluetoothSerial.h>
#include <Preferences.h>   // guarda los ejes de la mano en la memoria flash
#include <esp_coexist.h>   // reparto de la antena entre Wi-Fi y Bluetooth
// Decodificador del protocolo estándar WIT: 0x55 0x53 + nueve bytes.
// La trama completa tiene 11 bytes y se valida con checksum antes de usarla.
#include <stdint.h>
#include <math.h>

// Vector y matriz 3×3 (definidos aquí arriba para los prototipos automáticos de Arduino).
struct V3 { float x, y, z; };
struct M3 { float m[3][3]; };

struct AngulosWit { float roll, pitch, yaw; };

class DecodificadorAngulosWit {
 public:
  bool alimentar(uint8_t byte, AngulosWit& salida) {
    if (n_ == 0 && byte != 0x55) return false;
    if (n_ < sizeof(buffer_)) buffer_[n_++] = byte;
    if (n_ < sizeof(buffer_)) return false;
    if (buffer_[0] != 0x55 || buffer_[1] != 0x53) {
      desplazar();
      return false;
    }
    uint8_t suma = 0;
    for (int i = 0; i < 10; ++i) suma += buffer_[i];
    const bool valido = suma == buffer_[10];
    if (valido) {
      salida.roll = grados(2);
      salida.pitch = grados(4);
      salida.yaw = grados(6);
      n_ = 0;
      return true;
    }
    // Si una trama llega corrupta, conserva cualquier cabecera 0x55 que
    // haya quedado dentro del buffer para recuperar sincronía antes.
    desplazar();
    return false;
  }

 private:
  uint8_t buffer_[11] = {};
  uint8_t n_ = 0;
  int16_t entero(int i) const {
    const uint16_t raw = static_cast<uint16_t>(buffer_[i]) |
                         (static_cast<uint16_t>(buffer_[i + 1]) << 8);
    const int32_t signedValue = raw < 0x8000 ? static_cast<int32_t>(raw)
                                             : static_cast<int32_t>(raw) - 0x10000;
    return static_cast<int16_t>(signedValue);
  }
  float grados(int i) const { return static_cast<float>(entero(i)) * (180.0f / 32768.0f); }
  void desplazar() {
    int inicio = 1;
    while (inicio < 11 && buffer_[inicio] != 0x55) ++inicio;
    n_ = static_cast<uint8_t>(11 - inicio);
    for (uint8_t i = 0; i < n_; ++i) buffer_[i] = buffer_[inicio + i];
  }
};

inline float diferenciaAngular(float a, float referencia) {
  float d = a - referencia;
  while (d > 180.0f) d -= 360.0f;
  while (d < -180.0f) d += 360.0f;
  return d;
}

inline float inclinacionNormalizada(float delta, float zonaMuerta, float limite, float signo,
                                    float exponente) {
  delta *= signo;
  const float magnitud = fabsf(delta);
  if (magnitud <= zonaMuerta) return 0.0f;
  const float escala = fminf(1.0f, (magnitud - zonaMuerta) / (limite - zonaMuerta));
  // Curva de respuesta: con exponente 2, a mitad de recorrido da 25 % (control fino).
  return copysignf(powf(escala, exponente), delta);
}

// ---------------------------------------------------------------------------
// Matemática 3D para interpretar el sensor como BRAZALETE.
// Restar ángulos de Euler (roll - rollNeutro) mezcla los ejes cuando el sensor
// no está horizontal en la muñeca: al levantar la mano cambiaban roll, pitch y
// yaw a la vez y el robot giraba en vez de avanzar. Por eso se calcula la
// ROTACIÓN RELATIVA a la postura neutra (R0ᵀ·R) y se expresa como vector de
// rotación (eje × ángulo, en grados) en el marco del sensor. Luego ese vector
// se proyecta sobre los ejes de la MANO, aprendidos con la calibración guiada.
// ---------------------------------------------------------------------------
inline V3 v3(float x, float y, float z) { return V3{x, y, z}; }
inline float punto(const V3& a, const V3& b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
inline V3 escalar(const V3& a, float k) { return v3(a.x * k, a.y * k, a.z * k); }
inline V3 restar(const V3& a, const V3& b) { return v3(a.x - b.x, a.y - b.y, a.z - b.z); }
inline float norma(const V3& a) { return sqrtf(punto(a, a)); }
inline V3 normalizar(const V3& a) { const float n = norma(a); return n > 1e-6f ? escalar(a, 1.0f / n) : v3(0, 0, 0); }

// Convención WIT: R = Rz(yaw) · Ry(pitch) · Rx(roll), ángulos en grados.
M3 matrizDesdeEuler(float rollDeg, float pitchDeg, float yawDeg) {
  const float k = 3.14159265f / 180.0f;
  const float cr = cosf(rollDeg * k), sr = sinf(rollDeg * k);
  const float cp = cosf(pitchDeg * k), sp = sinf(pitchDeg * k);
  const float cy = cosf(yawDeg * k), sy = sinf(yawDeg * k);
  M3 r;
  r.m[0][0] = cy * cp; r.m[0][1] = cy * sp * sr - sy * cr; r.m[0][2] = cy * sp * cr + sy * sr;
  r.m[1][0] = sy * cp; r.m[1][1] = sy * sp * sr + cy * cr; r.m[1][2] = sy * sp * cr - cy * sr;
  r.m[2][0] = -sp;     r.m[2][1] = cp * sr;                r.m[2][2] = cp * cr;
  return r;
}

// aᵀ · b
M3 transpuestaPor(const M3& a, const M3& b) {
  M3 r;
  for (int i = 0; i < 3; ++i)
    for (int j = 0; j < 3; ++j)
      r.m[i][j] = a.m[0][i] * b.m[0][j] + a.m[1][i] * b.m[1][j] + a.m[2][i] * b.m[2][j];
  return r;
}

// Rotación de 'grados' alrededor del eje vertical del mundo, aplicada a la izquierda.
M3 girarAlrededorVertical(const M3& a, float grados) {
  const float c = cosf(grados * 3.14159265f / 180.0f), s = sinf(grados * 3.14159265f / 180.0f);
  M3 r = a;
  for (int j = 0; j < 3; ++j) {
    r.m[0][j] = c * a.m[0][j] - s * a.m[1][j];
    r.m[1][j] = s * a.m[0][j] + c * a.m[1][j];
  }
  return r;
}

// Vector de rotación (eje unitario × ángulo en grados) de una matriz de rotación.
V3 vectorRotacion(const M3& r) {
  const float traza = r.m[0][0] + r.m[1][1] + r.m[2][2];
  const float angulo = acosf(fmaxf(-1.0f, fminf(1.0f, (traza - 1.0f) * 0.5f)));
  if (angulo < 1e-4f) return v3(0, 0, 0);
  const float k = (angulo * 180.0f / 3.14159265f) / (2.0f * sinf(angulo));
  return v3((r.m[2][1] - r.m[1][2]) * k, (r.m[0][2] - r.m[2][0]) * k, (r.m[1][0] - r.m[0][1]) * k);
}


// Entrada: BWT901CL por Bluetooth Classic SPP. La placa debe ser ESP32 original.
#define USAR_BRAZALETE_WITMOTION 1
const char* IMU_BT_NOMBRE = "HC-06"; // el manual indica que puede aparecer como MAC en el primer emparejamiento
const char* IMU_BT_PIN = "1234";     // PIN de emparejamiento documentado por WITMotion
// MAC del brazalete (la imprime el escaneo en el Monitor Serie). Vacío = escanear
// y conectarse al primer dispositivo llamado HC-06 / WT... / BWT...
const char* IMU_BT_MAC = "20:19:09:06:08:72";
BluetoothSerial SerialBT;
bool bluetoothListo = false;
TaskHandle_t tareaConexionBT = nullptr;
TaskHandle_t tareaWebH = nullptr;
// loop() usa unos 2,3 KB de pila: los 8 KB que trae Arduino por defecto le
// quitan RAM al Bluetooth y al Wi-Fi, que van muy justos en este proyecto.
SET_LOOP_TASK_STACK_SIZE(4608);
// ---------------------------------------------------------------------------
// GESTOS DEL BRAZALETE (respecto a la postura neutra):
//   mano hacia adelante/arriba  -> avanza      mano hacia abajo -> retrocede
//   apuntar a la izquierda      -> gira a la izquierda (y a la derecha igual)
//   girar la muñeca             -> gira el robot hacia ese lado
// Los ejes de la mano se aprenden con la CALIBRACIÓN GUIADA (orden "gestos"):
// funciona aunque el brazalete esté puesto torcido. Se guardan en la memoria
// del ESP32; al encender solo hace falta el neutro (1 s con la mano quieta).
// ---------------------------------------------------------------------------
const float IMU_ZONA_MUERTA_DEG = 15.0f;  // gesto menor = quieto
const float IMU_LIMITE_DEG = 40.0f;       // a este ángulo, velocidad máxima
const float IMU_EXPONENTE = 1.5f;  // 1 = lineal; 2 = muy suave al inicio
const float IMU_V_MAX = 0.20f;     // [m/s] avance máximo con el brazalete
const float IMU_W_MAX = 1.2f;      // [rad/s] giro máximo con el brazalete
const bool IMU_USAR_APUNTAR = true;      // apuntar izq/der (yaw) también hace girar
const bool IMU_USAR_GIRO_MUNECA = true;  // girar la muñeca hace girar
// Suavizado: acelera suave y frena rápido (0.0-1.0; más alto = más rápido).
const float IMU_SUAVIZADO_ACELERAR = 0.35f;
const float IMU_SUAVIZADO_FRENAR = 0.70f;
// Deriva del yaw: mientras no se apunta, el "frente" se re-centra despacio.
const float IMU_YAW_RECENTRADO_S = 4.0f;
// Calibración del neutro: promedio de la postura durante este tiempo.
const uint32_t IMU_CAL_MS = 1000;
const float IMU_CAL_TOLERANCIA_DEG = 6.0f;  // si la mano se mueve más, se reinicia
// Calibración guiada: el gesto debe superar este ángulo y quedarse quieto.
const float IMU_GESTO_MIN_DEG = 25.0f;
const uint32_t IMU_GESTO_QUIETO_MS = 600;

// Configure aquí sus redes Wi-Fi de 2.4 GHz antes de cargar el programa
// (o configúrelas directamente desde la pestaña "Red" de la app Android).
// El ESP32 SOLO ve redes de 2.4 GHz. Se prueban en orden, 15 s cada una.
// La PC con CoppeliaSim debe estar en la misma red local (mismo router).
//
// SUS CONTRASEÑAS NO VAN EN ESTE ARCHIVO. Este .ino se versiona y el
// repositorio es público. Las credenciales reales van en wifi_secrets.h,
// que está en .gitignore y nunca se sube:
//
//     cp wifi_secrets_ejemplo.h wifi_secrets.h    y edítelo
//
// Si no existe ese archivo, el firmware compila igual con los marcadores de
// posición de abajo y la red se configura desde la pestaña "Red" de la app.
#if __has_include("wifi_secrets.h")
#include "wifi_secrets.h"
#endif

struct RedWiFi { const char* nombre; const char* clave; };
const RedWiFi REDES_WIFI[] = {
#ifdef WIFI_SECRETS_REDES
  WIFI_SECRETS_REDES
#else
  {"TU_RED_WIFI_2.4G", "TU_CONTRASENA_WIFI"},
  // {"OTRA_RED_2.4G", "OTRA_CONTRASENA"},
#endif
};
const int NUM_REDES = sizeof(REDES_WIFI) / sizeof(REDES_WIFI[0]);
int redActual = 0;
String wifiPersonalSsid = "";
String wifiPersonalClave = "";
bool usarWifiPersonal = false;
char wifiPendienteSsid[33] = "";
char wifiPendienteClave[65] = "";
String redWifiActual = REDES_WIFI[0].nombre;  // red que se está intentando
const uint32_t WIFI_INTENTO_MS = 15000;

// ---------------------------------------------------------------------------
// Medidas del robot: las mismas del gemelo en CoppeliaSim.
// MIDA SU ROBOT REAL y corrija estos dos valores si son distintos.
// ---------------------------------------------------------------------------
const float R_RUEDA = 0.033;  // radio de la rueda [m]
const float L_EJE = 0.110;    // separación entre las dos ruedas [m]

// Límites de seguridad: las órdenes más grandes se recortan a estos valores.
const float V_MAX = 0.30;  // velocidad de avance máxima [m/s]
const float W_MAX = 3.0;   // velocidad de giro máxima [rad/s]

// ---------------------------------------------------------------------------
// CALIBRACIÓN del motor (lazo abierto, sin encoders). Valores de partida para
// motores TT 1:48; mídalos en su robot (ver LEEME.md, "Calibración").
// ---------------------------------------------------------------------------
const float W_RUEDA_MAX = 15.0;  // velocidad de la rueda con PWM al 100 % [rad/s]
const float PWM_MINIMO = 0.35;   // fracción de PWM bajo la cual el motor no arranca
const float W_RUEDA_QUIETA = 0.05;  // |velocidad| menor que esto [rad/s] = motor apagado

// Tiempos
const uint32_t WATCHDOG_MS = 500;         // sin orden de movimiento durante 500 ms -> parar
const unsigned long PERIODO_UDP_MS = 50;  // 20 Hz, igual que el paso de la simulación
const unsigned long PARPADEO_MS = 200;    // LED mientras busca la red Wi-Fi

// ---------------------------------------------------------------------------
// Pines (ESP32 DevKit V1, ESP32-WROOM-32). Según la hoja de datos de Espressif
// (ESP32 Series Datasheet, secciones 2.3.1, 2.6 y 3) evitamos:
//   GPIO 0, 2, 5, 12, 15: pines de arranque ("strapping"), deciden cómo arranca el chip
//   GPIO 6 a 11: conectados a la memoria flash
//   GPIO 34 a 39: solo entrada, no pueden manejar el L298N
//   GPIO 1 y 3: puerto serie (USB) para programar y para el Monitor Serie
//   GPIO 12 a 15: además son JTAG (depuración)
// Los elegidos son salidas comunes, sin otra función al arrancar.
// En el L298N quite los puentes (jumpers) de ENA y ENB: el ESP32 manda el PWM.
// ---------------------------------------------------------------------------
const int PIN_ENA = 25;  // PWM motor izquierdo  (L298N ENA)
const int PIN_IN1 = 26;  // sentido motor izquierdo (L298N IN1)
const int PIN_IN2 = 27;  // sentido motor izquierdo (L298N IN2)
const int PIN_ENB = 23;  // PWM motor derecho    (L298N ENB)
const int PIN_IN3 = 22;  // sentido motor derecho (L298N IN3)
const int PIN_IN4 = 21;  // sentido motor derecho (L298N IN4)

// Este chasis se cableo con la polaridad de los DOS motores invertida (por
// falta de espacio no cabian de otra forma). Sin compensarlo, adelante va
// atras Y la izquierda gira a la derecha: una sola inversion explica las dos,
// porque girar es una rueda adelante y la otra atras.
//
// Se compensa en moverRueda(), en el ULTIMO paso antes de los pines, y no
// antes. Es a proposito: aplicarVelocidad() ya ha escrito wIzquierda,
// wDerecha, vActual y wActual -- lo que viaja al gemelo por UDP y a la app en
// la trama "state" -- asi que esos valores siguen diciendo la verdad fisica.
// Invirtiendo mas arriba, el robot andaria bien pero CoppeliaSim mostraria el
// gemelo yendo al reves del robot real.
//
// Si algun dia se recablean los motores con la polaridad normal, basta con
// poner esto en false. El arreglo "de verdad" son dos cables intercambiados en
// los bornes del L298N.
const bool MOTORES_INVERTIDOS = true;
// Libres para la siguiente fase: GPIO 18 (TRIG) y 19 (ECHO) del HC-SR04.

// LED azul de la placa DevKit V1. GPIO 2 es pin de arranque, pero usarlo como
// salida DESPUÉS de arrancar no molesta (la placa ya trae el LED ahí).
//   parpadea = buscando la red Wi-Fi | encendido = teléfono conectado | apagado = esperando
const int LED_PIN = 2;

// PWM con la API LEDC del núcleo 3.x: ledcAttach(pin, frecuencia, bits) y
// ledcWrite(pin, ciclo). 1 kHz va bien con el L298N y los motores TT.
const uint32_t PWM_FRECUENCIA = 1000;          // [Hz]
const uint8_t PWM_BITS = 10;                   // ciclo de 0 a 1023
const uint32_t PWM_TOPE = (1 << PWM_BITS) - 1;

// Puertos
const uint16_t PUERTO_HTTP = 80;          // página de control
const uint16_t PUERTO_WEBSOCKET = 81;     // órdenes del teléfono
const uint16_t PUERTO_GEMELO = 5005;      // UDP del gemelo, si la orden no trae "port"
const size_t LARGO_MAXIMO_ORDEN = 200;    // [bytes] una orden válida es mucho más corta

// Página web por Wi-Fi
const char* NOMBRE_EN_RED = "amec";        // nombre con el que responde a subir_pagina.py (amec2, ... por equipo)
const char* CLAVE_SUBIDA = "amec2026";       // clave para subir/borrar archivos de la página (cámbiela en local si lo desea)

// ---------------------------------------------------------------------------
// Objetos de red
// ---------------------------------------------------------------------------
WebServer servidor(PUERTO_HTTP);
WebSocketsServer webSocket(PUERTO_WEBSOCKET);
WiFiUDP udp;

// ---------------------------------------------------------------------------
// Estado del robot
// ---------------------------------------------------------------------------
float vActual = 0.0;      // lo que el robot está haciendo ahora (ya recortado)
float wActual = 0.0;
float wIzquierda = 0.0;   // velocidades mandadas a las ruedas [rad/s]
float wDerecha = 0.0;
bool enMovimiento = false;
bool paradoPorWatchdog = false;
uint32_t ultimoMoveMs = 0;

bool hayGemelo = false;   // ¿ya nos dijeron la IP de la PC?
bool gemeloAuto = false;  // true = IP aprendida del "hola" de CoppeliaSim
uint32_t ultimoHolaGemeloMs = 0;
const uint16_t PUERTO_LOCAL_UDP = 5006;   // aquí llegan los "hola" del gemelo
const uint32_t HOLA_TIMEOUT_MS = 5000;    // sin "hola" -> volver a broadcast
IPAddress ipGemelo;
uint16_t puertoGemelo = PUERTO_GEMELO;
uint32_t secuencia = 0;   // número de cada datagrama UDP (el gemelo descarta los viejos)
unsigned long ultimoEnvioUdpMs = 0;

bool wifiConectado = false;
bool motoresListos = false;
// Arranca en MANUAL a proposito. El brazalete es un accesorio, no un
// requisito: con la bateria degradada no es fiable, y arrancar en su modo hacia
// que cada reinicio -- incluido un bajon de tension o un grabado de firmware --
// dejara el robot obedeciendo solo a un aparato que puede estar apagado.
// Manual manda; al brazalete se entra a peticion expresa desde la app.
bool modoBrazalete = false;  // true = control por brazalete IMU, false = control manual desde app

DecodificadorAngulosWit decodificadorIMU;
AngulosWit angulosIMU{};
bool imuCalibrada = false;
bool bloqueadoPorStop = false;
bool imuBTConectado = false;  // estado actualizado únicamente desde loop()
// Postura neutra (orientación de referencia) y vertical del mundo vista desde el sensor.
M3 R0 = matrizDesdeEuler(0, 0, 0);
V3 arribaSensor = v3(0, 0, 1);
// Ejes de la MANO en el marco del sensor (aprendidos y guardados en memoria):
//   ejeAvance: girar la mano alrededor de él en + es el gesto de AVANZAR
//   ejeMuneca: girar alrededor de él en + es GIRAR LA MUÑECA A LA IZQUIERDA
V3 ejeAvance = v3(0, 1, 0);
V3 ejeMuneca = v3(1, 0, 0);
bool ejesAprendidos = false;
// Últimos gestos medidos [grados] y su traducción, para el panel y el Monitor Serie.
float gestoAvance = 0.0f, gestoMuneca = 0.0f, gestoApuntar = 0.0f;

// Calibración: primero el neutro; después, si hace falta, los dos gestos.
enum PasoCal : uint8_t { CAL_NEUTRO, CAL_GESTO_AVANCE, CAL_GESTO_MUNECA, CAL_VOLVER_NEUTRO, CAL_LISTA };
PasoCal pasoCal = CAL_NEUTRO;
bool aprenderGestos = false;   // true = después del neutro, pedir los gestos
const char* mensajeCal = "";
uint16_t muestrasCal = 0;
uint32_t inicioCalMs = 0;
float rollRefCal = 0.0f, pitchRefCal = 0.0f, yawRefCal = 0.0f;
float sumaDRoll = 0.0f, sumaDPitch = 0.0f, sumaDYaw = 0.0f;
V3 gestoCandidato = v3(0, 0, 0);
uint32_t gestoQuietoDesdeMs = 0;
Preferences memoria;

// La página de control (HTML + JavaScript) está al final del archivo.
// Página de rescate /admin (dentro del firmware, al final del archivo).
extern const char PAGINA_ADMIN[] PROGMEM;

// ===========================================================================
// Motores
// ===========================================================================

void configurarMotores() {
  int pinesSentido[] = {PIN_IN1, PIN_IN2, PIN_IN3, PIN_IN4};
  for (int pin : pinesSentido) {
    pinMode(pin, OUTPUT);
    digitalWrite(pin, LOW);  // arrancar con los motores apagados
  }
  const bool enaListo = ledcAttach(PIN_ENA, PWM_FRECUENCIA, PWM_BITS);
  const bool enbListo = ledcAttach(PIN_ENB, PWM_FRECUENCIA, PWM_BITS);
  motoresListos = enaListo && enbListo;
  if (!motoresListos) {
    Serial.println("ERROR: no se pudo configurar el PWM de los motores");
  }
  ledcWrite(PIN_ENA, 0);
  ledcWrite(PIN_ENB, 0);
}

// Convierte una velocidad de rueda [rad/s] en sentido (IN) y potencia (PWM).
// Lazo abierto: supone que la rueda gira proporcional al PWM (ver calibración).
void moverRueda(int pinPwm, int pinA, int pinB, float w) {
  // Cableado invertido: ver MOTORES_INVERTIDOS. Solo afecta a los dos
  // digitalWrite de sentido; rapidez = fabs(w) no se entera del signo.
  if (MOTORES_INVERTIDOS) w = -w;
  if (!motoresListos) {
    digitalWrite(pinA, LOW);
    digitalWrite(pinB, LOW);
    ledcWrite(pinPwm, 0);
    return;
  }
  float rapidez = fabs(w);
  if (rapidez < W_RUEDA_QUIETA) {  // motor apagado (gira libre hasta parar)
    digitalWrite(pinA, LOW);
    digitalWrite(pinB, LOW);
    ledcWrite(pinPwm, 0);
    return;
  }
  digitalWrite(pinA, w > 0 ? HIGH : LOW);  // adelante: A=1, B=0
  digitalWrite(pinB, w > 0 ? LOW : HIGH);  // atrás:    A=0, B=1
  float fraccion = PWM_MINIMO + (1.0 - PWM_MINIMO) * min(rapidez / W_RUEDA_MAX, 1.0f);
  ledcWrite(pinPwm, (uint32_t)(fraccion * PWM_TOPE));
}

// ===========================================================================
// Cinemática diferencial: (v, w) -> (wL, wR)
// ===========================================================================

void aplicarVelocidad(float v, float w) {
  v = constrain(v, -V_MAX, V_MAX);
  w = constrain(w, -W_MAX, W_MAX);

  float wL = (v - w * L_EJE / 2) / R_RUEDA;
  float wR = (v + w * L_EJE / 2) / R_RUEDA;

  // Si una rueda pide más de lo que el motor da, bajamos las dos en la misma
  // proporción: el robot va más lento pero sigue la misma curva.
  float mayor = max(fabs(wL), fabs(wR));
  if (mayor > W_RUEDA_MAX) {
    wL = wL * W_RUEDA_MAX / mayor;
    wR = wR * W_RUEDA_MAX / mayor;
  }

  if (!motoresListos) {
    wL = 0.0f;
    wR = 0.0f;
  }

  wIzquierda = wL;
  wDerecha = wR;
  // Lo que el robot hace de verdad (cinemática directa), para el gemelo y la app
  vActual = R_RUEDA * (wR + wL) / 2;
  wActual = R_RUEDA * (wR - wL) / L_EJE;

  moverRueda(PIN_ENA, PIN_IN1, PIN_IN2, wIzquierda);
  moverRueda(PIN_ENB, PIN_IN3, PIN_IN4, wDerecha);
}

void detener() {
  aplicarVelocidad(0.0, 0.0);
  enMovimiento = false;
}

// Olvida el neutro: las próximas tramas (~1 s con la muñeca quieta) lo fijan.
// conGestos = true: después del neutro pide los dos gestos (calibración guiada).
void iniciarCalibracion(bool conGestos) {
  detener();
  imuCalibrada = false;
  muestrasCal = 0;
  pasoCal = CAL_NEUTRO;
  aprenderGestos = conGestos || !ejesAprendidos;
  mensajeCal = "Paso 1: mano quieta en posicion NEUTRA (como si sostuvieras un control)";
  Serial.println(conGestos || !ejesAprendidos
                     ? "CALIBRACION GUIADA. Paso 1/3: mantenga la mano quieta en posicion neutra..."
                     : "Calibrando neutro: mantenga la mano quieta...");
}

void cargarWifiPersonal() {
  memoria.begin("amec", true);
  wifiPersonalSsid = memoria.getString("wssid", "");
  wifiPersonalClave = memoria.getString("wpass", "");
  memoria.end();
  usarWifiPersonal = wifiPersonalSsid.length() > 0;
  if (usarWifiPersonal) {
    Serial.printf("Wi-Fi personalizado guardado: %s\n", wifiPersonalSsid.c_str());
  }
}

void guardarWifiPersonal(const char* ssid, const char* clave) {
  memoria.begin("amec", false);
  memoria.putString("wssid", ssid);
  memoria.putString("wpass", clave);
  memoria.end();
  wifiPersonalSsid = ssid;
  wifiPersonalClave = clave;
  usarWifiPersonal = wifiPersonalSsid.length() > 0;
}

void cargarEjes() {
  memoria.begin("amec", true);
  ejesAprendidos = memoria.getBool("ejes", false);
  if (ejesAprendidos) {
    ejeAvance = v3(memoria.getFloat("ax", 0), memoria.getFloat("ay", 1), memoria.getFloat("az", 0));
    ejeMuneca = v3(memoria.getFloat("mx", 1), memoria.getFloat("my", 0), memoria.getFloat("mz", 0));
  }
  memoria.end();
  Serial.println(ejesAprendidos ? "Ejes de la mano cargados de la memoria."
                                : "Sin ejes guardados: se hara la calibracion guiada de gestos.");
}

void guardarEjes() {
  memoria.begin("amec", false);
  memoria.putFloat("ax", ejeAvance.x); memoria.putFloat("ay", ejeAvance.y); memoria.putFloat("az", ejeAvance.z);
  memoria.putFloat("mx", ejeMuneca.x); memoria.putFloat("my", ejeMuneca.y); memoria.putFloat("mz", ejeMuneca.z);
  memoria.putBool("ejes", true);
  memoria.end();
  ejesAprendidos = true;
}

// ===========================================================================
// Mensajes al teléfono (WebSocket)
// ===========================================================================

// Estado que el ESP32 devuelve a cada orden:
// {"type":"state","v":..,"w":..,"wL":..,"wR":..,"twin":"ip:puerto" o "","wd":false,"t_ms":..}
// "wd" = true si la última parada la hizo el watchdog.
String textoEstado() {
  JsonDocument doc;
  doc["type"] = "state";
  doc["v"] = vActual;
  doc["w"] = wActual;
  doc["wL"] = wIzquierda;
  doc["wR"] = wDerecha;
  doc["twin"] = hayGemelo ? ipGemelo.toString() + ":" + String(puertoGemelo)
                          : String("broadcast:") + String(PUERTO_GEMELO);
  doc["wd"] = paradoPorWatchdog;
  doc["imuConnected"] = imuBTConectado;
  doc["imuCalibrated"] = imuCalibrada;
  doc["blocked"] = bloqueadoPorStop;
  doc["calMsg"] = imuBTConectado && !imuCalibrada ? mensajeCal : "";
  doc["step"] = static_cast<int>(pasoCal);  // 0 neutro, 1 avanzar, 2 muñeca, 3 volver, 4 lista
  if (imuBTConectado && !imuCalibrada) {
    // Progreso para los anillos del asistente de calibración.
    const uint32_t ahora = millis();
    if (pasoCal == CAL_NEUTRO) {
      doc["holdMs"] = muestrasCal ? ahora - inicioCalMs : 0;
      doc["holdNeed"] = IMU_CAL_MS;
    } else {
      doc["relMag"] = norma(rotacionRelativa());
      doc["holdMs"] = gestoQuietoDesdeMs ? ahora - gestoQuietoDesdeMs : 0;
      doc["holdNeed"] = IMU_GESTO_QUIETO_MS;
    }
    doc["gmin"] = IMU_GESTO_MIN_DEG;
  }
  doc["guided"] = aprenderGestos;
  doc["learned"] = ejesAprendidos;
  doc["dz"] = IMU_ZONA_MUERTA_DEG;
  doc["lim"] = IMU_LIMITE_DEG;
  doc["vmax"] = IMU_V_MAX;
  doc["wmax"] = IMU_W_MAX;
  doc["rssi"] = wifiConectado ? WiFi.RSSI() : 0;
  doc["ssid"] = wifiConectado ? redWifiActual : "";
  doc["ip"] = wifiConectado ? WiFi.localIP().toString() : "";
  doc["braceletMode"] = modoBrazalete;
  if (imuBTConectado) {
    doc["roll"] = angulosIMU.roll;
    doc["pitch"] = angulosIMU.pitch;
    doc["yaw"] = angulosIMU.yaw;
  }
  if (imuCalibrada) {
    doc["gAvance"] = gestoAvance;    // + = mano hacia adelante/arriba
    doc["gMuneca"] = gestoMuneca;    // + = muñeca girada a la izquierda
    doc["gApuntar"] = gestoApuntar;  // + = apuntando a la izquierda
  }
  doc["t_ms"] = millis();
  String texto;
  serializeJson(doc, texto);
  return texto;
}

// ---------------------------------------------------------------------------
// ARQUITECTURA: dos tareas.
//   loop()      -> CONTROL: brazalete, motores, watchdog, UDP al gemelo. Nunca espera.
//   tareaWeb()  -> página (puerto 80) y WebSocket (81). Puede esperar a un
//                  navegador lento (hasta 5 s) sin congelar el robot.
// Reglas para que no se pisen:
//   - Solo tareaWeb() usa los objetos servidor y webSocket.
//   - tareaWeb() NO mueve motores ni cambia la calibración: pone ÓRDENES en
//     una cola y loop() las ejecuta (atenderOrdenesWeb()).
//   - loop() pide enviar el estado con enviarEstadoATodos() (solo marca un aviso).
// ---------------------------------------------------------------------------
enum TipoOrden : uint8_t {
  ORDEN_STOP = 1,
  ORDEN_CAL,
  ORDEN_GESTOS,
  ORDEN_TWIN,
  ORDEN_MODE,
  ORDEN_MOVE,
  ORDEN_WIFI
};
struct OrdenWeb {
  uint8_t tipo;
  uint32_t ip;
  uint16_t puerto;
  float v;
  float w;
  bool flag;
};
QueueHandle_t colaOrdenes = nullptr;
volatile bool pedirEstado = false;     // loop() -> tareaWeb(): enviar estado ya
volatile int clientesWeb = 0;          // tareaWeb() -> loop(): para el LED

void encolarOrden(uint8_t tipo, uint32_t ip, uint16_t puerto, float v = 0.0f, float w = 0.0f, bool flag = false) {
  const OrdenWeb o{tipo, ip, puerto, v, w, flag};
  if (colaOrdenes) xQueueSend(colaOrdenes, &o, 0);
}
void encolarOrden(uint8_t tipo) { encolarOrden(tipo, 0, 0, 0.0f, 0.0f, false); }

void enviarEstado(uint8_t cliente) {   // solo desde tareaWeb()
  String texto = textoEstado();
  webSocket.sendTXT(cliente, texto);
}

void enviarEstadoATodos() {            // desde cualquier tarea: solo pide el envío
  pedirEstado = true;
}

void difundirEstado() {                // solo desde tareaWeb()
  String texto = textoEstado();
  webSocket.broadcastTXT(texto);
}

// Error: {"type":"error","msg":"..."}
void enviarError(uint8_t cliente, const char* mensaje) {
  JsonDocument doc;
  doc["type"] = "error";
  doc["msg"] = mensaje;
  String texto;
  serializeJson(doc, texto);
  webSocket.sendTXT(cliente, texto);
  Serial.print("Orden rechazada: ");
  Serial.println(mensaje);
}

// ===========================================================================
// Órdenes del teléfono
// ===========================================================================

// {"cmd":"twin","ip":"<IP de la PC>","port":5005}
void ordenGemelo(uint8_t cliente, JsonDocument& doc) {
  const char* textoIp = doc["ip"];
  IPAddress ip;
  if (textoIp == nullptr || !ip.fromString(textoIp)) {
    enviarError(cliente, "twin necesita una ip valida, por ejemplo 192.168.1.50");
    return;
  }
  long puerto = doc["port"] | (long)PUERTO_GEMELO;
  if (puerto < 1 || puerto > 65535) {
    enviarError(cliente, "port debe estar entre 1 y 65535");
    return;
  }
  encolarOrden(ORDEN_TWIN, static_cast<uint32_t>(ip), static_cast<uint16_t>(puerto));
}

void procesarOrden(uint8_t cliente, uint8_t* datos, size_t largo) {
  if (largo > LARGO_MAXIMO_ORDEN) {
    enviarError(cliente, "orden demasiado larga");
    return;
  }
  JsonDocument doc;
  DeserializationError error = deserializeJson(doc, datos, largo);
  if (error) {
    enviarError(cliente, "JSON invalido");
    return;
  }
  const char* cmd = doc["cmd"];
  if (cmd == nullptr) {
    enviarError(cliente, "falta cmd");
  } else if (strcmp(cmd, "move") == 0) {
    if (modoBrazalete) {
      enviarError(cliente, "move no disponible: desactive el modo brazalete primero");
    } else {
      const float v = doc["v"] | 0.0f;
      const float w = doc["w"] | 0.0f;
      if (!isfinite(v) || !isfinite(w)) {
        enviarError(cliente, "move necesita numeros validos en v y w");
      } else {
        encolarOrden(ORDEN_MOVE, 0, 0, v, w, false);
      }
    }
  } else if (strcmp(cmd, "mode") == 0) {
    if (!doc["bracelet"].is<bool>()) {
      enviarError(cliente, "mode necesita 'bracelet' booleano");
    } else {
      encolarOrden(ORDEN_MODE, 0, 0, 0.0f, 0.0f, doc["bracelet"].as<bool>());
    }
  } else if (strcmp(cmd, "wifi") == 0) {
    const char* ssid = doc["ssid"];
    const char* pass = doc["pass"] | "";
    if (ssid == nullptr || strlen(ssid) == 0 || strlen(ssid) > 32 || strlen(pass) > 64) {
      enviarError(cliente, "wifi necesita ssid (1-32) y pass (0-64)");
    } else {
      strncpy(wifiPendienteSsid, ssid, sizeof(wifiPendienteSsid) - 1);
      wifiPendienteSsid[sizeof(wifiPendienteSsid) - 1] = '\0';
      strncpy(wifiPendienteClave, pass, sizeof(wifiPendienteClave) - 1);
      wifiPendienteClave[sizeof(wifiPendienteClave) - 1] = '\0';
      encolarOrden(ORDEN_WIFI);
    }
  } else if (strcmp(cmd, "stop") == 0) {
    encolarOrden(ORDEN_STOP);
  } else if (strcmp(cmd, "twin") == 0) {
    ordenGemelo(cliente, doc);
  } else if (strcmp(cmd, "cal") == 0) {
    encolarOrden(ORDEN_CAL);
  } else if (strcmp(cmd, "gestos") == 0) {
    encolarOrden(ORDEN_GESTOS);
  } else {
    enviarError(cliente, "cmd desconocido: use move, mode, wifi, stop, cal, gestos o twin");
  }
}

// La biblioteca WebSockets llama a esta función cuando pasa algo.
// Corre dentro de webSocket.loop(), es decir, dentro de tareaWeb().
void eventoWebSocket(uint8_t cliente, WStype_t tipo, uint8_t* datos, size_t largo) {
  switch (tipo) {
    case WStype_CONNECTED:
      Serial.print("Panel web conectado desde ");
      Serial.println(webSocket.remoteIP(cliente));
      enviarEstado(cliente);
      break;
    case WStype_DISCONNECTED:
      // El brazalete sigue mandando: cerrar el panel no detiene el robot.
      Serial.println("Panel web desconectado.");
      break;
    case WStype_TEXT:
      procesarOrden(cliente, datos, largo);
      break;
    default:
      break;  // binario, ping, pong: la biblioteca los atiende sola
  }
}

// ===========================================================================
// Watchdog y gemelo
// ===========================================================================

void revisarWatchdog() {
  // Resta con signo: evita desbordamiento unsigned si ultimoMoveMs se actualizó
  // en el mismo milisegundo y cubre la vuelta de millis() a los ~49 días.
  const uint32_t ahora = static_cast<uint32_t>(millis());
  const int32_t transcurrido = static_cast<int32_t>(ahora - ultimoMoveMs);
  if (enMovimiento && transcurrido >= static_cast<int32_t>(WATCHDOG_MS)) {
    detener();
    paradoPorWatchdog = true;
    Serial.println("Watchdog: 500 ms sin órdenes, robot detenido");
    enviarEstadoATodos();
  }
}

// ===========================================================================
// Brazalete: calibración guiada e interpretación de gestos
// ===========================================================================

// Rotación de la mano desde la postura neutra, como vector de rotación [grados]
// expresado en el marco del sensor.
V3 rotacionRelativa() {
  const M3 R = matrizDesdeEuler(angulosIMU.roll, angulosIMU.pitch, angulosIMU.yaw);
  return vectorRotacion(transpuestaPor(R0, R));
}

// Ejes de la mano corregidos para la postura neutra actual: horizontales y
// perpendiculares entre sí (así avanzar, girar y apuntar no se mezclan).
V3 ejeAvanceN = v3(0, 1, 0), ejeMunecaN = v3(1, 0, 0);
void prepararEjes() {
  ejeAvanceN = normalizar(restar(ejeAvance, escalar(arribaSensor, punto(ejeAvance, arribaSensor))));
  V3 m = restar(ejeMuneca, escalar(arribaSensor, punto(ejeMuneca, arribaSensor)));
  m = restar(m, escalar(ejeAvanceN, punto(m, ejeAvanceN)));
  ejeMunecaN = normalizar(m);
}

void avisoCal(const char* mensajeWeb, const char* mensajeSerie) {
  mensajeCal = mensajeWeb;
  Serial.println(mensajeSerie);
  enviarEstadoATodos();
}

// Un paso de la calibración con la trama recién llegada.
void pasoCalibracion() {
  static V3 avancePendiente = v3(0, 1, 0);
  static PasoCal despuesDeNeutro = CAL_LISTA;
  const uint32_t ahora = millis();
  detener();
  ultimoMoveMs = ahora;

  if (pasoCal == CAL_NEUTRO) {
    // Promedia la postura durante IMU_CAL_MS. Las diferencias se miden
    // respecto a la primera muestra para que ±180° no arruine el promedio.
    if (muestrasCal == 0) {
      rollRefCal = angulosIMU.roll;
      pitchRefCal = angulosIMU.pitch;
      yawRefCal = angulosIMU.yaw;
      sumaDRoll = sumaDPitch = sumaDYaw = 0.0f;
      inicioCalMs = ahora;
    }
    const float dR = diferenciaAngular(angulosIMU.roll, rollRefCal);
    const float dP = diferenciaAngular(angulosIMU.pitch, pitchRefCal);
    const float dY = diferenciaAngular(angulosIMU.yaw, yawRefCal);
    if (fabsf(dR) > IMU_CAL_TOLERANCIA_DEG || fabsf(dP) > IMU_CAL_TOLERANCIA_DEG ||
        fabsf(dY) > IMU_CAL_TOLERANCIA_DEG) {
      muestrasCal = 0;  // la mano se movió: empezar de nuevo
      return;
    }
    sumaDRoll += dR;
    sumaDPitch += dP;
    sumaDYaw += dY;
    ++muestrasCal;
    if (ahora - inicioCalMs < IMU_CAL_MS || muestrasCal < 5) return;
    const float r = rollRefCal + sumaDRoll / muestrasCal;
    const float p = pitchRefCal + sumaDPitch / muestrasCal;
    const float y = yawRefCal + sumaDYaw / muestrasCal;
    R0 = matrizDesdeEuler(r, p, y);
    arribaSensor = v3(R0.m[2][0], R0.m[2][1], R0.m[2][2]);  // vertical del mundo, vista desde el sensor
    Serial.printf("Neutro listo (%u muestras): roll=%.1f pitch=%.1f yaw=%.1f\n", muestrasCal, r, p, y);
    if (aprenderGestos) {
      pasoCal = CAL_GESTO_AVANCE;
      gestoQuietoDesdeMs = 0;
      avisoCal("Paso 2 de 3: haz el gesto de AVANZAR (mano hacia adelante/arriba) y mantenlo 1 s",
               "Paso 2/3: haga el gesto de AVANZAR (mano hacia adelante o arriba) y mantengalo 1 s...");
      return;
    }
    prepararEjes();
    pasoCal = CAL_LISTA;
  }

  if (pasoCal == CAL_GESTO_AVANCE || pasoCal == CAL_GESTO_MUNECA) {
    const V3 rel = rotacionRelativa();
    if (norma(rel) < IMU_GESTO_MIN_DEG) {
      gestoQuietoDesdeMs = 0;
      return;
    }
    if (gestoQuietoDesdeMs == 0 || norma(restar(rel, gestoCandidato)) > 5.0f) {
      gestoCandidato = rel;  // todavía se está moviendo: esperar a que se quede quieta
      gestoQuietoDesdeMs = ahora;
      return;
    }
    if (ahora - gestoQuietoDesdeMs < IMU_GESTO_QUIETO_MS) return;
    gestoQuietoDesdeMs = 0;
    // Se descarta la parte de "apuntar" (giro alrededor de la vertical).
    const V3 horizontal = restar(rel, escalar(arribaSensor, punto(rel, arribaSensor)));
    if (pasoCal == CAL_GESTO_AVANCE) {
      if (norma(horizontal) < 0.6f * IMU_GESTO_MIN_DEG) {
        avisoCal("Eso parecio APUNTAR a un lado. Inclina la mano hacia adelante/arriba",
                 "  Ese gesto parece 'apuntar'. Incline la mano hacia adelante/arriba.");
        return;
      }
      avancePendiente = normalizar(horizontal);
      Serial.printf("  Gesto de avanzar registrado (%.0f grados).\n", norma(horizontal));
      pasoCal = CAL_VOLVER_NEUTRO;
      despuesDeNeutro = CAL_GESTO_MUNECA;
      avisoCal("Bien. Vuelve a la posicion neutra", "  Vuelva a la posicion neutra...");
    } else {
      const V3 resto = restar(horizontal, escalar(avancePendiente, punto(horizontal, avancePendiente)));
      if (norma(resto) < 0.6f * IMU_GESTO_MIN_DEG) {
        avisoCal("Eso se parece a AVANZAR. Gira la muneca como una perilla, hacia la izquierda",
                 "  Ese gesto se parece al de avanzar. Gire la muneca (como una perilla) a la izquierda.");
        return;
      }
      ejeAvance = avancePendiente;
      ejeMuneca = normalizar(resto);
      guardarEjes();
      prepararEjes();
      Serial.printf("  Gesto de girar registrado (%.0f grados). Ejes guardados en memoria.\n", norma(resto));
      pasoCal = CAL_VOLVER_NEUTRO;
      despuesDeNeutro = CAL_LISTA;
      avisoCal("Listo. Vuelve a la posicion neutra para empezar a manejar",
               "  Gestos configurados. Vuelva a la posicion neutra para empezar.");
    }
    return;
  }

  if (pasoCal == CAL_VOLVER_NEUTRO) {
    if (norma(rotacionRelativa()) > 0.6f * IMU_ZONA_MUERTA_DEG) return;
    pasoCal = despuesDeNeutro;
    if (pasoCal == CAL_GESTO_MUNECA) {
      avisoCal("Paso 3 de 3: GIRA la muneca hacia la IZQUIERDA (como una perilla) y mantenla 1 s",
               "Paso 3/3: GIRE la muneca hacia la IZQUIERDA (como una perilla) y mantengala 1 s...");
      return;
    }
  }

  if (pasoCal == CAL_LISTA) {
    imuCalibrada = true;
    bloqueadoPorStop = false;  // acabamos de comprobar que la mano está en neutro
    mensajeCal = "";
    Serial.println("Brazalete listo: adelante/arriba = avanza, abajo = retrocede, "
                   "apuntar o girar la muneca = gira.");
    enviarEstadoATodos();
  }
}

// Suavizado asimétrico: acelera suave, frena rápido.
float suavizar(float actual, float objetivo) {
  const bool frenando = fabsf(objetivo) < fabsf(actual) || objetivo * actual < 0.0f;
  return actual + (frenando ? IMU_SUAVIZADO_FRENAR : IMU_SUAVIZADO_ACELERAR) * (objetivo - actual);
}

// El brazalete no transmite consignas: envía ángulos WIT; aquí se convierten
// en gestos de la mano y después en v/w.
void leerBrazalete() {
#if USAR_BRAZALETE_WITMOTION
  static uint32_t ultimaTelemetriaMs = 0;
  static uint32_t ultimaTramaMs = 0;
  static float vSuave = 0.0f, wSuave = 0.0f;
  if (!bluetoothListo) return;
  if (!imuBTConectado) {
    while (SerialBT.available()) SerialBT.read();
    return;
  }
  while (SerialBT.available()) {
    if (!decodificadorIMU.alimentar(static_cast<uint8_t>(SerialBT.read()), angulosIMU)) continue;
    const uint32_t ahora = millis();
    const float dt = ultimaTramaMs ? fminf((ahora - ultimaTramaMs) / 1000.0f, 0.5f) : 0.1f;
    ultimaTramaMs = ahora;

    if (!imuCalibrada) {
      if (modoBrazalete) {
        pasoCalibracion();
        vSuave = wSuave = 0.0f;
      }
      continue;
    }
    // En modo manual, seguimos leyendo y calculando gestos para telemetría en vivo,
    // pero NO movemos los motores ni alteramos el watchdog del control manual.
    if (!modoBrazalete) {
      const V3 rel = rotacionRelativa();
      gestoAvance = punto(rel, ejeAvanceN);
      gestoMuneca = punto(rel, ejeMunecaN);
      gestoApuntar = punto(rel, arribaSensor);
      vSuave = wSuave = 0.0f;
      continue;
    }
    if (!wifiConectado) {
      detener();
      bloqueadoPorStop = true;
      ultimoMoveMs = ahora;
      continue;
    }

    // 1) Gestos respecto al neutro, en grados, sobre los ejes de la mano.
    const V3 rel = rotacionRelativa();
    gestoAvance = punto(rel, ejeAvanceN);     // + = mano hacia adelante/arriba
    gestoMuneca = punto(rel, ejeMunecaN);     // + = muñeca girada a la izquierda
    gestoApuntar = punto(rel, arribaSensor);  // + = apuntando a la izquierda (antihorario)

    // 2) Deriva del yaw: mientras no se apunta, el "frente" sigue despacio a la mano.
    if (fabsf(gestoApuntar) < IMU_ZONA_MUERTA_DEG) {
      R0 = girarAlrededorVertical(R0, gestoApuntar * fminf(1.0f, dt / IMU_YAW_RECENTRADO_S));
    }

    // 3) Gestos -> fracción de velocidad (-1..1) con zona muerta y curva.
    const float fAvance = inclinacionNormalizada(gestoAvance, IMU_ZONA_MUERTA_DEG, IMU_LIMITE_DEG,
                                                 1.0f, IMU_EXPONENTE);
    const float fMuneca = IMU_USAR_GIRO_MUNECA
        ? inclinacionNormalizada(gestoMuneca, IMU_ZONA_MUERTA_DEG, IMU_LIMITE_DEG, 1.0f, IMU_EXPONENTE)
        : 0.0f;
    const float fApuntar = IMU_USAR_APUNTAR
        ? inclinacionNormalizada(gestoApuntar, IMU_ZONA_MUERTA_DEG, IMU_LIMITE_DEG, 1.0f, IMU_EXPONENTE)
        : 0.0f;
    const float fGiro = constrain(fMuneca + fApuntar, -1.0f, 1.0f);

    // Diagnóstico a 5 Hz en el Monitor Serie y en el panel web.
    if (ahora - ultimaTelemetriaMs >= 200) {
      ultimaTelemetriaMs = ahora;
      Serial.printf("GESTO avance=%+5.0f muneca=%+5.0f apuntar=%+5.0f | v=%+.2f w=%+.2f | bloqueado=%u\n",
                    gestoAvance, gestoMuneca, gestoApuntar, vSuave, wSuave,
                    bloqueadoPorStop ? 1u : 0u);
    }
    // 4) Seguro: tras un stop o una reconexión, esperar a que vuelva a neutro.
    if (bloqueadoPorStop) {
      if (fAvance == 0.0f && fGiro == 0.0f) {
        bloqueadoPorStop = false;
      } else {
        detener();
        vSuave = wSuave = 0.0f;
        ultimoMoveMs = ahora;
        continue;
      }
    }

    // 5) Suavizado y envío a las ruedas. En neutro frena rápido y termina en cero.
    if (!enMovimiento) vSuave = wSuave = 0.0f;  // tras un stop/watchdog, partir de cero
    vSuave = suavizar(vSuave, fAvance * IMU_V_MAX);
    wSuave = suavizar(wSuave, fGiro * IMU_W_MAX);
    if (fAvance == 0.0f && fabsf(vSuave) < 0.01f) vSuave = 0.0f;
    if (fGiro == 0.0f && fabsf(wSuave) < 0.05f) wSuave = 0.0f;
    aplicarVelocidad(vSuave, wSuave);
    enMovimiento = (vSuave != 0.0f || wSuave != 0.0f);
    paradoPorWatchdog = false;
    ultimoMoveMs = ahora;
  }
#endif
}

void revisarConexionBrazalete() {
#if USAR_BRAZALETE_WITMOTION
  if (!bluetoothListo) return;
  const bool conectado = SerialBT.connected();
  if (conectado == imuBTConectado) return;
  imuBTConectado = conectado;
    if (!conectado) {
    if (modoBrazalete) {
      iniciarCalibracion(false);
      bloqueadoPorStop = true;
    } else {
      imuCalibrada = false;
      muestrasCal = 0;
      pasoCal = CAL_NEUTRO;
    }
    Serial.println("Brazalete desconectado.");
  } else {
    Serial.println("Enlace SPP activo: sostenga la muñeca neutral para calibrar.");
  }
  enviarEstadoATodos();
#endif
}

// BluetoothSerial::connect() hace búsqueda SPP bloqueante. Aislamos las
// reconexiones en una tarea: loop() sigue atendiendo watchdog y motores.
bool esNombreBrazalete(String nombre) {
  nombre.toUpperCase();
  String buscado = IMU_BT_NOMBRE;
  buscado.toUpperCase();
  return nombre == buscado || nombre.indexOf("HC-06") >= 0 ||
         nombre.startsWith("WT") || nombre.startsWith("BWT");
}

void mantenerConexionBrazalete(void*) {
#if USAR_BRAZALETE_WITMOTION
  BTAddress direccion;
  bool hayDireccion = false;
  if (strlen(IMU_BT_MAC) > 0) {
    direccion = BTAddress(String(IMU_BT_MAC));
    hayDireccion = true;
  }
  // Escanear Bluetooth ocupa la radio que comparte con el Wi-Fi: primero se
  // deja que el Wi-Fi se conecte (máximo 15 s).
  for (int i = 0; i < 30 && WiFi.status() != WL_CONNECTED; ++i) vTaskDelay(pdMS_TO_TICKS(500));
  for (;;) {
    if (!SerialBT.connected()) {
      if (!hayDireccion) {
        Serial.println("Escaneando Bluetooth Classic (10 s)...");
        BTScanResults* res = SerialBT.discover(10000);
        const int n = res ? res->getCount() : 0;
        Serial.printf("  %d dispositivo(s) encontrado(s)\n", n);
        for (int i = 0; i < n; ++i) {
          BTAdvertisedDevice* d = res->getDevice(i);
          const String nombre = d->haveName() ? String(d->getName().c_str()) : String("");
          Serial.printf("  BT %s  \"%s\"  RSSI %d\n", d->getAddress().toString().c_str(),
                        nombre.c_str(), d->haveRSSI() ? d->getRSSI() : 0);
          if (!hayDireccion && esNombreBrazalete(nombre)) {
            direccion = d->getAddress();
            hayDireccion = true;
          }
        }
        SerialBT.discoverClear();
        if (!hayDireccion) {
          Serial.println("Brazalete no visto: revise que esté encendido (LED azul parpadeando).");
        }
      }
      if (hayDireccion) {
        Serial.printf("Conectando al brazalete %s ...\n", direccion.toString().c_str());
        if (SerialBT.connect(direccion)) {
          Serial.println("Brazalete conectado por Bluetooth SPP.");
        } else {
          Serial.println("No se pudo conectar; se reintentará.");
        }
      }
    }
    vTaskDelay(pdMS_TO_TICKS(1500));
  }
#else
  vTaskDelete(nullptr);
#endif
}

// Cada 50 ms: {"seq":n,"t_ms":..,"wL":..,"wR":..,"v":..,"w":..}
// Se envía siempre que haya Wi-Fi, también con el robot quieto (manda ceros).
// Sin "twin" configurado va por broadcast (p. ej. 192.168.1.255): cualquier PC
// de la red que escuche el puerto 5005 lo recibe.
void enviarAlGemelo(unsigned long ahora) {
  static bool primerPaqueteReportado = false;
  static uint32_t ultimoErrorUdpMs = 0;
  if (!wifiConectado || ahora - ultimoEnvioUdpMs < PERIODO_UDP_MS) {
    return;
  }
  ultimoEnvioUdpMs = ahora;
  const IPAddress destino = hayGemelo ? ipGemelo : WiFi.broadcastIP();
  const uint16_t puertoDestino = hayGemelo ? puertoGemelo : PUERTO_GEMELO;
  JsonDocument doc;
  doc["seq"] = ++secuencia;
  doc["t_ms"] = ahora;
  doc["wL"] = wIzquierda;
  doc["wR"] = wDerecha;
  doc["v"] = vActual;
  doc["w"] = wActual;
  char texto[128];
  size_t largo = serializeJson(doc, texto, sizeof(texto));
  if (largo == 0 || largo >= sizeof(texto) || !udp.beginPacket(destino, puertoDestino)) {
    if (static_cast<uint32_t>(ahora - ultimoErrorUdpMs) >= 1000) {
      ultimoErrorUdpMs = static_cast<uint32_t>(ahora);
      Serial.printf("ERROR UDP: no se pudo preparar paquete a %s:%u\n",
                    destino.toString().c_str(), puertoDestino);
    }
    return;
  }
  const size_t bytesEscritos = udp.write((const uint8_t*)texto, largo);
  const bool enviado = udp.endPacket();
  if (!enviado || bytesEscritos != largo) {
    if (static_cast<uint32_t>(ahora - ultimoErrorUdpMs) >= 1000) {
      ultimoErrorUdpMs = static_cast<uint32_t>(ahora);
      Serial.printf("ERROR UDP: envio incompleto a %s:%u (%u/%u bytes)\n",
                    destino.toString().c_str(), puertoDestino,
                    static_cast<unsigned>(bytesEscritos), static_cast<unsigned>(largo));
    }
  } else if (!primerPaqueteReportado) {
    Serial.printf("UDP activo: enviando al gemelo %s:%u%s\n",
                  destino.toString().c_str(), puertoDestino,
                  hayGemelo ? "" : " (broadcast)");
    primerPaqueteReportado = true;
  }
}

// Autodescubrimiento: el broadcast llega a CoppeliaSim, que responde
// {"gemelo":"hola"} cada segundo. Con eso el ESP32 aprende la IP de la PC y
// pasa a unicast (el broadcast por Wi-Fi pierde hasta 2/3 de los paquetes).
void revisarRespuestaGemelo() {
  for (int n = udp.parsePacket(); n > 0; n = udp.parsePacket()) {
    char buf[48];
    const int largo = udp.read(buf, sizeof(buf) - 1);
    buf[largo > 0 ? largo : 0] = '\0';
    const IPAddress ip = udp.remoteIP();
    // subir_pagina.py pregunta "buscar amec" por broadcast: se le responde
    // para que sepa la IP de este ESP32 sin tener que escribirla.
    if (strncmp(buf, "buscar ", 7) == 0) {
      if (strcmp(buf + 7, NOMBRE_EN_RED) == 0) {
        udp.beginPacket(ip, udp.remotePort());
        udp.printf("{\"amec\":\"%s\"}", NOMBRE_EN_RED);
        udp.endPacket();
      }
      continue;
    }
    if (strstr(buf, "gemelo") == nullptr) continue;
    ultimoHolaGemeloMs = millis();
    if (hayGemelo && !gemeloAuto) continue;  // una IP puesta a mano manda
    if (!hayGemelo || ip != ipGemelo) {
      ipGemelo = ip;
      puertoGemelo = PUERTO_GEMELO;
      hayGemelo = true;
      gemeloAuto = true;
      Serial.printf("Gemelo encontrado en %s: envío directo (unicast).\n", ip.toString().c_str());
      enviarEstadoATodos();
    }
  }
  if (gemeloAuto && millis() - ultimoHolaGemeloMs > HOLA_TIMEOUT_MS) {
    hayGemelo = false;
    gemeloAuto = false;
    Serial.println("El gemelo dejó de responder: volviendo a broadcast.");
    enviarEstadoATodos();
  }
}

// Órdenes escritas en el Monitor Serie (terminar con Enter):
//   twin 192.168.1.50   -> enviar el gemelo solo a esa PC
//   twin broadcast      -> volver a broadcast
//   cal                 -> recalibrar el neutro del brazalete
//   stop                -> detener hasta volver a neutro
void revisarSerie() {
  static String linea;
  while (Serial.available()) {
    const char c = static_cast<char>(Serial.read());
    if (c != '\n' && c != '\r') {
      if (linea.length() < 64) linea += c;
      continue;
    }
    linea.trim();
    if (linea.length() == 0) continue;
    if (linea == "cal") {
      iniciarCalibracion(false);
    } else if (linea == "gestos") {
      iniciarCalibracion(true);
    } else if (linea == "modo manual") {
      detener();
      modoBrazalete = false;
      bloqueadoPorStop = false;
      Serial.println("Modo cambiado a MANUAL (control desde app).");
    } else if (linea == "modo brazalete") {
      detener();
      modoBrazalete = true;
      bloqueadoPorStop = true;
      Serial.println("Modo cambiado a BRAZALETE (vuelva a neutro para manejar).");
    } else if (linea == "stop") {
      detener();
      if (modoBrazalete) bloqueadoPorStop = true;
      Serial.println("Stop recibido.");
    } else if (linea == "twin broadcast") {
      hayGemelo = false;
      gemeloAuto = false;
      Serial.println("Gemelo: broadcast al puerto 5005 (autodescubrimiento activo).");
    } else if (linea.startsWith("twin ")) {
      IPAddress ip;
      if (ip.fromString(linea.substring(5))) {
        ipGemelo = ip;
        puertoGemelo = PUERTO_GEMELO;
        hayGemelo = true;
        gemeloAuto = false;
        Serial.printf("Gemelo en %s:%u\n", ipGemelo.toString().c_str(), puertoGemelo);
      } else {
        Serial.println("IP invalida. Ejemplo: twin 192.168.1.50");
      }
    } else {
      Serial.println("Ordenes: cal | gestos | stop | twin <ip> | twin broadcast");
    }
    linea = "";
    enviarEstadoATodos();
  }
}

// ===========================================================================
// Wi-Fi y LED
// ===========================================================================

void conectarWiFi() {
  WiFi.mode(WIFI_STA);
  // Diagnóstico: redes de 2.4 GHz que ve el ESP32 (no ve las de 5 GHz).
  const int n = WiFi.scanNetworks();
  Serial.printf("Redes Wi-Fi visibles (2.4 GHz): %d\n", n);
  for (int i = 0; i < n; ++i) {
    bool nuestra = false;
    for (int r = 0; r < NUM_REDES; ++r) nuestra |= (WiFi.SSID(i) == REDES_WIFI[r].nombre);
    Serial.printf("  %-32s canal %2d  RSSI %d%s\n", WiFi.SSID(i).c_str(), WiFi.channel(i),
                  WiFi.RSSI(i), nuestra ? "  <-- configurada" : "");
  }
  WiFi.scanDelete();
  // Con Bluetooth Classic activo, el Wi-Fi DEBE usar ahorro de energía (modem
  // sleep): así la radio se reparte entre los dos. Con setSleep(false) el Wi-Fi
  // se quedaba sin turnos y la página tardaba 7-8 s o se colgaba.
  WiFi.setSleep(true);
  intentarRed(0);
  // El núcleo reconecta solo si la red se cae; loop() lo vigila.
}

uint32_t inicioIntentoWiFiMs = 0;

int totalRedesWiFi() {
  return NUM_REDES + (usarWifiPersonal ? 1 : 0);
}

void intentarRed(int i) {
  const int total = totalRedesWiFi();
  redActual = ((i % total) + total) % total;
  const char* ssid = nullptr;
  const char* clave = nullptr;
  if (usarWifiPersonal && redActual == 0) {
    ssid = wifiPersonalSsid.c_str();
    clave = wifiPersonalClave.c_str();
  } else {
    const int idx = usarWifiPersonal ? redActual - 1 : redActual;
    ssid = REDES_WIFI[idx].nombre;
    clave = REDES_WIFI[idx].clave;
  }
  redWifiActual = ssid;
  WiFi.disconnect();
  WiFi.begin(ssid, clave);
  inicioIntentoWiFiMs = millis();
  Serial.printf("Conectando a %s ...\n", redWifiActual.c_str());
}

void revisarWiFi() {
  static uint32_t ultimoAvisoMs = 0;
  const wl_status_t estado = WiFi.status();
  bool conectado = (estado == WL_CONNECTED);
  if (!conectado && millis() - ultimoAvisoMs >= 5000) {
    ultimoAvisoMs = millis();
    // 1 = red no encontrada, 4 = falló (clave?), 6 = desconectado/intentando
    Serial.printf("Wi-Fi sin conexión a %s (estado %d)...\n", redWifiActual.c_str(), static_cast<int>(estado));
  }
  if (!conectado && totalRedesWiFi() > 1 && millis() - inicioIntentoWiFiMs >= WIFI_INTENTO_MS) {
    intentarRed(redActual + 1);  // probar la siguiente red de la lista
  }
  if (conectado && !wifiConectado) {
    Serial.println();
    Serial.printf("Wi-Fi conectado a %s. IP del ESP32: %s  (broadcast %s)\n", redWifiActual.c_str(),
                  WiFi.localIP().toString().c_str(), WiFi.broadcastIP().toString().c_str());
    Serial.print("Listo. Abra en el teléfono: http://");
    Serial.println(WiFi.localIP());
    // Sin mDNS (http://amec.local) a propósito: costaba 6 KB de RAM y hacía
    // recibir todo el tráfico multicast de la red. subir_pagina.py encuentra
    // al ESP32 preguntando por UDP (ver revisarRespuestaGemelo).
  } else if (!conectado && wifiConectado) {
    Serial.println("Se perdió la red Wi-Fi: robot detenido, reconectando...");
    detener();
#if USAR_BRAZALETE_WITMOTION
    bloqueadoPorStop = true;  // no reanudar con la muñeca aún inclinada
#endif
  }
  wifiConectado = conectado;
}

void actualizarLed(unsigned long ahora) {
  if (!wifiConectado) {
    digitalWrite(LED_PIN, (ahora / PARPADEO_MS) % 2);  // parpadea
  } else {
    digitalWrite(LED_PIN, clientesWeb > 0 ? HIGH : LOW);
  }
}

// ===========================================================================
// Página web: archivos en la memoria flash (LittleFS)
// ---------------------------------------------------------------------------
// La interfaz (index.html, estilo.css, app.js) NO está dentro del firmware:
// vive en la carpeta data/ y se sube por Wi-Fi, sin recompilar:
//   - SUBIR_PAGINA.bat (o: python subir_pagina.py)   -> sube toda la carpeta data/
//   - o en el navegador: http://<IP del ESP32>/admin  -> arrastrar archivos
// Si un archivo existe también como .gz, se sirve el comprimido.
// /admin está siempre dentro del firmware: sirve de rescate si index.html falla.
// ===========================================================================

File archivoSubida;
bool subidaAutorizada = false;
String rutaSubida;

String tipoContenido(const String& ruta) {
  if (ruta.endsWith(".html") || ruta.endsWith(".htm")) return "text/html; charset=utf-8";
  if (ruta.endsWith(".css")) return "text/css; charset=utf-8";
  if (ruta.endsWith(".js")) return "application/javascript; charset=utf-8";
  if (ruta.endsWith(".json")) return "application/json";
  if (ruta.endsWith(".svg")) return "image/svg+xml";
  if (ruta.endsWith(".png")) return "image/png";
  if (ruta.endsWith(".jpg") || ruta.endsWith(".jpeg")) return "image/jpeg";
  if (ruta.endsWith(".ico")) return "image/x-icon";
  return "application/octet-stream";
}

// Nombre de archivo seguro: "/nombre.ext", sin carpetas ni "..".
bool rutaValida(String& ruta) {
  ruta.trim();
  const int barra = ruta.lastIndexOf('/');
  if (barra >= 0) ruta = ruta.substring(barra + 1);
  if (ruta.length() == 0 || ruta.length() > 30 || ruta.indexOf("..") >= 0 || ruta.indexOf('\\') >= 0) return false;
  ruta = "/" + ruta;
  return true;
}

bool servirArchivo(String ruta) {
  if (ruta.endsWith("/")) ruta += "index.html";
  const String tipo = tipoContenido(ruta);
  if (LittleFS.exists(ruta + ".gz")) ruta += ".gz";  // streamFile añade Content-Encoding: gzip
  else if (!LittleFS.exists(ruta)) return false;
  File f = LittleFS.open(ruta, "r");
  if (!f) return false;
  servidor.sendHeader("Cache-Control", "no-cache");  // ver al instante la versión recién subida
  servidor.streamFile(f, tipo);
  f.close();
  return true;
}

void atenderPagina() {
  if (!servirArchivo("/")) {
    // Aún no se subió la interfaz: mostrar la página de rescate.
    servidor.sendHeader("Location", "/admin");
    servidor.send(302, "text/plain", "Interfaz no instalada: abra /admin");
  }
}

void atenderAdmin() {
  servidor.send_P(200, "text/html; charset=utf-8", PAGINA_ADMIN);
}

void atenderNoEncontrado() {
  if (!servirArchivo(servidor.uri())) {
    servidor.send(404, "text/plain", "No existe: " + servidor.uri());
  }
}

// GET /api/archivos -> {"total":..,"usado":..,"archivos":[{"n":"/index.html","b":1234},..]}
void atenderListaArchivos() {
  JsonDocument doc;
  doc["total"] = LittleFS.totalBytes();
  doc["usado"] = LittleFS.usedBytes();
  JsonArray lista = doc["archivos"].to<JsonArray>();
  File raiz = LittleFS.open("/");
  for (File f = raiz.openNextFile(); f; f = raiz.openNextFile()) {
    JsonObject o = lista.add<JsonObject>();
    o["n"] = String("/") + f.name();
    o["b"] = f.size();
    f.close();
  }
  String texto;
  serializeJson(doc, texto);
  servidor.send(200, "application/json", texto);
}

// POST /api/subir?clave=...  (multipart; el nombre del archivo es la ruta)
void recibirTrozoSubida() {
  HTTPUpload& subida = servidor.upload();
  if (subida.status == UPLOAD_FILE_START) {
    encolarOrden(ORDEN_STOP);  // por seguridad: mientras se escribe la flash, el robot quieto
    rutaSubida = subida.filename;
    subidaAutorizada = servidor.arg("clave") == CLAVE_SUBIDA && rutaValida(rutaSubida);
    if (subidaAutorizada) {
      archivoSubida = LittleFS.open(rutaSubida, "w");
      subidaAutorizada = static_cast<bool>(archivoSubida);
    }
  } else if (subida.status == UPLOAD_FILE_WRITE) {
    if (subidaAutorizada && archivoSubida) archivoSubida.write(subida.buf, subida.currentSize);
  } else if (subida.status == UPLOAD_FILE_END) {
    if (archivoSubida) archivoSubida.close();
    if (subidaAutorizada) Serial.printf("Web: subido %s (%u bytes)\n", rutaSubida.c_str(), subida.totalSize);
  } else if (subida.status == UPLOAD_FILE_ABORTED) {
    if (archivoSubida) archivoSubida.close();
    if (subidaAutorizada) LittleFS.remove(rutaSubida);
    subidaAutorizada = false;
  }
}

void finSubida() {
  if (subidaAutorizada) servidor.send(200, "application/json", "{\"ok\":true,\"archivo\":\"" + rutaSubida + "\"}");
  else servidor.send(403, "application/json", "{\"ok\":false,\"error\":\"clave incorrecta o nombre invalido\"}");
}

// POST /api/borrar?clave=...&ruta=/archivo
void atenderBorrar() {
  String ruta = servidor.arg("ruta");
  if (servidor.arg("clave") != CLAVE_SUBIDA || !rutaValida(ruta)) {
    servidor.send(403, "application/json", "{\"ok\":false}");
    return;
  }
  const bool ok = LittleFS.remove(ruta);  // solo ese archivo exacto
  servidor.send(ok ? 200 : 404, "application/json", ok ? "{\"ok\":true}" : "{\"ok\":false}");
}

// GET /api/wifi -> estado Wi-Fi y redes conocidas para la app móvil
void atenderWifiInfo() {
  JsonDocument doc;
  doc["ssid"] = wifiConectado ? redWifiActual : "";
  doc["ip"] = wifiConectado ? WiFi.localIP().toString() : "";
  doc["rssi"] = wifiConectado ? WiFi.RSSI() : 0;
  doc["customSsid"] = wifiPersonalSsid;
  JsonArray conocidas = doc["known"].to<JsonArray>();
  for (int i = 0; i < NUM_REDES; ++i) {
    conocidas.add(REDES_WIFI[i].nombre);
  }
  String texto;
  serializeJson(doc, texto);
  servidor.send(200, "application/json", texto);
}

void configurarServidorWeb() {
  if (!LittleFS.begin(true)) {  // true = formatear si es la primera vez
    Serial.println("ERROR: no se pudo montar LittleFS (use la particion Huge APP).");
  } else {
    Serial.printf("LittleFS: %u de %u bytes usados.\n", LittleFS.usedBytes(), LittleFS.totalBytes());
  }
  servidor.on("/", HTTP_GET, atenderPagina);
  servidor.on("/admin", HTTP_GET, atenderAdmin);
  servidor.on("/api/archivos", HTTP_GET, atenderListaArchivos);
  servidor.on("/api/wifi", HTTP_GET, atenderWifiInfo);
  servidor.on("/api/subir", HTTP_POST, finSubida, recibirTrozoSubida);
  servidor.on("/api/borrar", HTTP_POST, atenderBorrar);
  servidor.onNotFound(atenderNoEncontrado);
  servidor.begin();
}

// ===========================================================================
// setup() y loop()
// ===========================================================================

void setup() {
  Serial.begin(115200);
  pinMode(LED_PIN, OUTPUT);
  configurarMotores();  // primero los motores, apagados
  detener();
  cargarEjes();         // ejes de la mano guardados (si ya se hizo la calibración guiada)
  cargarWifiPersonal(); // red Wi-Fi personalizada guardada desde la app (si existe)
  iniciarCalibracion(false);
  conectarWiFi();       // antes que el Bluetooth: la radio es compartida
#if USAR_BRAZALETE_WITMOTION
  SerialBT.disableSSP();  // modo PIN fijo clásico usado por el módulo HC-06
  if (!SerialBT.begin("AMEC-Brazalete", true, true)) {
    Serial.println("ERROR: Bluetooth Classic SPP no disponible; revise que sea ESP32 original.");
  } else {
    if (SerialBT.setPin(IMU_BT_PIN, strlen(IMU_BT_PIN))) {
      bluetoothListo = true;
      // Wi-Fi y Bluetooth comparten la misma antena. El brazalete manda pocos
      // bytes, la página web muchos: se le da prioridad al Wi-Fi.
      esp_err_t coex = esp_coex_preference_set(ESP_COEX_PREFER_WIFI);
      Serial.printf("[coex prefer wifi: %s]\n", esp_err_to_name(coex));
      Serial.println("BWT901CL inalámbrico: encienda el sensor y mantenga la muñeca neutral.");
    } else {
      Serial.println("ERROR: no se pudo configurar el PIN Bluetooth; enlace deshabilitado.");
      SerialBT.end();
    }
  }
#endif

  configurarServidorWeb();  // interfaz desde LittleFS + subida por Wi-Fi
  // Seguridad: si loop() se bloquea más de ~5 s, el ESP32 se reinicia y los
  // motores arrancan apagados (configurarMotores()).
  enableLoopWDT();

  webSocket.begin();
  webSocket.onEvent(eventoWebSocket);
  // Ping cada 2 s; si el teléfono no responde 2 veces, se da por desconectado.
  webSocket.enableHeartbeat(2000, 1000, 2);
  colaOrdenes = xQueueCreate(8, sizeof(OrdenWeb));
  // La web corre aparte del control (ver "ARQUITECTURA"). Misma prioridad que
  // loop(): cuando la web espera a un navegador, loop() sigue trabajando.
  if (xTaskCreatePinnedToCore(tareaWeb, "web", 4096, nullptr, 1, &tareaWebH, 1) != pdPASS) {
    Serial.println("ERROR: no se pudo crear la tarea web (poca RAM).");
  }

  udp.begin(PUERTO_LOCAL_UDP);  // desde aquí se envía y aquí llegan los "hola"
#if USAR_BRAZALETE_WITMOTION
  if (bluetoothListo) {
    if (xTaskCreatePinnedToCore(mantenerConexionBrazalete, "conexionBWT901CL", 2560,
                                nullptr, 1, &tareaConexionBT, 0) != pdPASS) {
      Serial.println("ERROR: no se pudo iniciar la tarea Bluetooth; control del brazalete deshabilitado.");
      bluetoothListo = false;
      SerialBT.end();
    }
  }
#endif
}

// loop() nunca espera (sin delay): cada vuelta revisa todo y sigue.
void loop() {
  unsigned long ahora = millis();
  revisarWiFi();
  atenderOrdenesWeb();      // órdenes que dejó la tareaWeb() (stop, calibrar, gemelo)
  revisarSerie();           // órdenes escritas en el Monitor Serie
  revisarConexionBrazalete();
  leerBrazalete();          // en modo brazalete, esta es la única entrada de movimiento
  revisarWatchdog();
  revisarRespuestaGemelo(); // "hola" de CoppeliaSim -> aprender su IP
  enviarAlGemelo(ahora);
  actualizarLed(ahora);
  // Diagnóstico de memoria cada 30 s (Bluetooth + Wi-Fi + web usan mucha RAM).
  static unsigned long ultimoHeapMs = 0;
  if (ahora - ultimoHeapMs >= 30000) {
    ultimoHeapMs = ahora;
    Serial.printf("RAM libre=%u  minima=%u  bloque_max=%u  | pila sobrante: loop=%u web=%u bt=%u\n",
                  ESP.getFreeHeap(), ESP.getMinFreeHeap(), ESP.getMaxAllocHeap(),
                  (unsigned)uxTaskGetStackHighWaterMark(nullptr),
                  tareaWebH ? (unsigned)uxTaskGetStackHighWaterMark(tareaWebH) : 0u,
                  tareaConexionBT ? (unsigned)uxTaskGetStackHighWaterMark(tareaConexionBT) : 0u);
  }
}

// Ejecuta en loop() las órdenes que llegaron por la web (ver "ARQUITECTURA").
void atenderOrdenesWeb() {
  OrdenWeb o;
  while (colaOrdenes && xQueueReceive(colaOrdenes, &o, 0) == pdTRUE) {
    switch (o.tipo) {
      case ORDEN_STOP:
        detener();
        if (modoBrazalete) bloqueadoPorStop = true;  // no volver a moverse hasta regresar al neutro
        paradoPorWatchdog = false;
        Serial.println(modoBrazalete
                           ? "Stop desde el panel/app: vuelva a neutro para reanudar."
                           : "Stop desde el panel/app (modo manual).");
        break;
      case ORDEN_MODE:
        if (modoBrazalete != o.flag) {
          detener();
          modoBrazalete = o.flag;
          bloqueadoPorStop = modoBrazalete;
          paradoPorWatchdog = false;
          Serial.printf("Modo cambiado a %s (desde la app).\n",
                        modoBrazalete ? "BRAZALETE" : "MANUAL");
        }
        break;
      case ORDEN_MOVE:
        if (!modoBrazalete && wifiConectado) {
          aplicarVelocidad(o.v, o.w);
          enMovimiento = (vActual != 0.0f || wActual != 0.0f);
          paradoPorWatchdog = false;
          ultimoMoveMs = static_cast<uint32_t>(millis());
        }
        break;
      case ORDEN_WIFI:
        detener();
        guardarWifiPersonal(wifiPendienteSsid, wifiPendienteClave);
        Serial.printf("Wi-Fi actualizado desde la app: intentando %s ...\n", wifiPersonalSsid.c_str());
        intentarRed(0);
        break;
      case ORDEN_CAL:
        iniciarCalibracion(false);
        break;
      case ORDEN_GESTOS:
        iniciarCalibracion(true);
        break;
      case ORDEN_TWIN:
        ipGemelo = IPAddress(o.ip);
        puertoGemelo = o.puerto;
        hayGemelo = true;
        gemeloAuto = false;  // IP puesta a mano: el autodescubrimiento no la cambia
        Serial.printf("Gemelo en %s:%u (desde el panel web)\n", ipGemelo.toString().c_str(), puertoGemelo);
        break;
    }
    enviarEstadoATodos();
  }
}

// Tarea de la página y el WebSocket. Si un navegador tarda en mandar su
// pedido, la que espera es esta tarea, no el control del robot.
// Guardia de memoria: Bluetooth Classic + Wi-Fi dejan muy poca RAM, y si se
// agota, el Bluetooth reinicia el ESP32. Cada descarga de la página reserva
// hasta ~6 KB (más si la conexión se atasca), así que con poca RAM libre las
// peticiones nuevas esperan en cola hasta que se recupere.
const uint32_t RAM_MINIMA_PAGINA = 20000;  // [bytes] para atender una petición HTTP nueva
const uint32_t RAM_MINIMA_ESTADO = 14000;  // [bytes] para mandar el estado por WebSocket

void tareaWeb(void*) {
  uint32_t ultimoEstadoMs = 0;
  for (;;) {
    const uint32_t libre = ESP.getFreeHeap();
    if (libre >= RAM_MINIMA_PAGINA) servidor.handleClient();  // página (puerto 80)
    webSocket.loop();         // panel en vivo (puerto 81)
    clientesWeb = webSocket.connectedClients();
    const uint32_t ahora = millis();
    // Estado al panel: 5 veces por segundo, o enseguida si loop() lo pidió.
    if (clientesWeb > 0 && libre >= RAM_MINIMA_ESTADO && (pedirEstado || ahora - ultimoEstadoMs >= 200)) {
      pedirEstado = false;
      ultimoEstadoMs = ahora;
      difundirEstado();
    }
    vTaskDelay(pdMS_TO_TICKS(2));
  }
}

// ===========================================================================
// /admin: página de rescate para subir la interfaz (siempre dentro del firmware).
// La interfaz completa está en la carpeta data/ y se sube por Wi-Fi.
// ===========================================================================

const char PAGINA_ADMIN[] PROGMEM = R"html(<!DOCTYPE html>
<html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>AMEC · Archivos de la página</title>
<style>
:root{color-scheme:dark;--bg:#0b1220;--card:#131c2e;--line:#24324a;--txt:#e6edf7;--mut:#8a9bb5;--acc:#ffb547;--ok:#3ddc97;--bad:#ff6b6b}
*{box-sizing:border-box}body{margin:0;font:15px/1.5 system-ui,sans-serif;background:var(--bg);color:var(--txt)}
main{max-width:640px;margin:auto;padding:20px}h1{font-size:1.3rem;margin:0 0 4px}p{color:var(--mut);margin:0 0 16px}
.card{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:16px;margin:12px 0}
#zona{border:2px dashed var(--line);border-radius:12px;padding:28px;text-align:center;color:var(--mut);cursor:pointer;transition:.15s}
#zona.sobre{border-color:var(--acc);color:var(--acc);background:#ffb5470d}
input{font:inherit;padding:9px 11px;border-radius:8px;border:1px solid var(--line);background:var(--bg);color:var(--txt);width:100%}
button,a.btn{font:inherit;font-weight:600;border:0;border-radius:8px;padding:8px 14px;background:var(--acc);color:#1a1300;cursor:pointer;text-decoration:none;display:inline-block}
table{width:100%;border-collapse:collapse}td{padding:7px 4px;border-bottom:1px solid var(--line)}td.n{text-align:right;color:var(--mut)}
.x{background:none;color:var(--bad);padding:2px 8px}#log{font:13px ui-monospace,monospace;white-space:pre-wrap;color:var(--mut)}
.barra{height:6px;background:var(--line);border-radius:3px;overflow:hidden;margin-top:8px}.barra i{display:block;height:100%;background:var(--acc)}
</style></head><body><main>
<h1>Archivos de la página web</h1><p>La interfaz vive en la memoria del ESP32. Suba aquí <b>index.html</b>, <b>estilo.css</b> y <b>app.js</b> (carpeta <code>data/</code>) sin recompilar el firmware.</p>
<div class="card"><label>Clave de subida<input id="clave" type="password" autocomplete="off"></label></div>
<div class="card"><div id="zona">Arrastre archivos aquí o toque para elegirlos<input id="sel" type="file" multiple hidden></div><div id="log"></div></div>
<div class="card"><table id="tabla"></table><div class="barra"><i id="uso"></i></div><p id="libre" style="margin:6px 0 0"></p></div>
<a class="btn" href="/">← Abrir la interfaz</a>
<script>
const $=id=>document.getElementById(id),clave=$('clave');clave.value=localStorage.getItem('claveSubida')||'';
clave.onchange=()=>localStorage.setItem('claveSubida',clave.value);
const log=t=>$('log').textContent+=t+'\n';
async function lista(){const r=await fetch('/api/archivos');const d=await r.json();
 $('tabla').innerHTML=d.archivos.map(a=>`<tr><td>${a.n}</td><td class="n">${(a.b/1024).toFixed(1)} KB</td><td class="n"><button class="x" data-n="${a.n}">borrar</button></td></tr>`).join('')||'<tr><td>Sin archivos: suba la interfaz.</td></tr>';
 $('uso').style.width=(100*d.usado/d.total)+'%';$('libre').textContent=`${(d.usado/1024).toFixed(0)} KB usados de ${(d.total/1024).toFixed(0)} KB`;
 document.querySelectorAll('.x').forEach(b=>b.onclick=async()=>{await fetch('/api/borrar?clave='+encodeURIComponent(clave.value)+'&ruta='+encodeURIComponent(b.dataset.n),{method:'POST'});lista();});}
async function subir(archivos){for(const f of archivos){const fd=new FormData();fd.append('archivo',f,f.name);
 const r=await fetch('/api/subir?clave='+encodeURIComponent(clave.value),{method:'POST',body:fd});log((r.ok?'✓ ':'✗ ')+f.name+(r.ok?'':' (¿clave?)'));}lista();}
const z=$('zona');z.onclick=()=>$('sel').click();$('sel').onchange=e=>subir(e.target.files);
z.ondragover=e=>{e.preventDefault();z.classList.add('sobre')};z.ondragleave=()=>z.classList.remove('sobre');
z.ondrop=e=>{e.preventDefault();z.classList.remove('sobre');subir(e.dataTransfer.files)};lista();
</script></main></body></html>)html";
