# 🤖 AMEC Gemelo Digital · Brazalete WitMotion & App Android

Sistema open-source completo de **robótica móvil diferencial y gemelo digital** que combina un **ESP32**, el brazalete IMU **WitMotion BWT901CL**, simulación en tiempo real en **CoppeliaSim** (UDP 20 Hz) y una aplicación móvil Android moderna diseñada con **Material Design 3 Expressive**.

---

## ✨ Características principales

- **Control por gestos (Brazalete WitMotion BWT901CL):**
  - Enlace Bluetooth Classic SPP directo entre el brazalete y el ESP32.
  - **Asistente guiado de calibración en 3 pasos** (`Neutro` → `Avanzar` → `Girar muñeca`) con anillos animados de progreso en la app.
  - **Radar gestual en vivo** con zona muerta configurable y medidores de inclinación (`Avanzar`, `Girar muñeca`, `Apuntar`).
- **Control Manual desde la App (desactivando el brazalete):**
  - Selector instantáneo **Brazalete ↔ Manual** directamente desde la pantalla principal.
  - **Joystick analógico 2D** y **Cruceta táctil (D-Pad)** con sliders de velocidad lineal (`v`) y angular (`w`).
  - **Watchdog de seguridad (500 ms)** y botón persistente de **Paro de Emergencia (`DETENER ROBOT`)**.
- **Gemelo Digital y Telemetría en tiempo real:**
  - Cinemática diferencial calculada en el ESP32 (`v`, `w`, `wL`, `wR`) y transmitida a **20 Hz por UDP (:5005)** hacia CoppeliaSim (con autodescubrimiento por broadcast y paso automático a unicast).
  - **Lienzo de odometría estimada** en vivo dentro de la app, medidores de ruedas y ángulos crudos del IMU (`roll`, `pitch`, `yaw`).
- **Gestión inteligente de Red y Wi-Fi:**
  - **Autodescubrimiento UDP del ESP32** (`Buscar ESP32`) sin tener que memorizar IPs.
  - Acceso rápido al selector Wi-Fi del teléfono y **cambio remoto de la red Wi-Fi 2.4 GHz del ESP32** guardado en memoria flash (NVS) con respaldo automático.

---

## 🧭 Arquitectura del sistema

```mermaid
flowchart LR
    IMU["⌚ Brazalete BWT901CL\n(Ángulos WIT)"] -->|"Bluetooth Classic SPP"| ESP["🧠 ESP32\nCinemática diferencial\n+ Watchdog 500 ms"]
    APP["📱 App Android\nMaterial Design 3 Expressive\n(Calibración / Manual / Red)"] <-->|"WebSocket :81 + HTTP :80"| ESP
    ESP -->|"PWM / Dirección"| MOT["⚙️ Driver L298N\n+ Motores TT"]
    ESP -->|"UDP :5005 (20 Hz)\n{v, w, wL, wR}"| SIM["💻 PC · CoppeliaSim\nGemelo Digital 3D"]
    SIM -.->|"UDP :5006 Autodescubrimiento"| ESP
```

---

## 🖥️ Gemelo Digital en CoppeliaSim

Escena `simulacion/coppeliasim/amec_gemelo.ttt` recibiendo velocidades diferenciales desde el ESP32 a 20 Hz:

![Gemelo Digital AMEC en CoppeliaSim](docs/screenshots/coppeliasim_gemelo.png)

---

## 🔌 Diagrama de cableado

Conexiones del ESP32 DevKit V1 con el puente H **L298N** y los motores TT (pines seguros sin conflictos de arranque):

![Diagrama de cableado ESP32 y L298N](docs/Diagrama_Cableado.png)

---

## 📁 Estructura del repositorio

```text
AMEC-GemeloDigital-WitMotion/
├── android/                     # App Android (Kotlin + Jetpack Compose + Material 3)
├── firmware/
│   ├── AMEC_WitMotion/
│   │   ├── AMEC_WitMotion.ino   # Firmware ESP32 (Brazalete + Manual + Wi-Fi NVS + UDP)
│   │   └── data/                # Interfaz web ligera en LittleFS (index.html, estilo.css, app.js)
│   ├── subir_pagina.py          # Script para subir data/ por Wi-Fi sin recompilar
│   └── SUBIR_PAGINA.bat
├── simulacion/
│   ├── coppeliasim/             # Escena amec_gemelo.ttt y script receptor_gemelo.lua
│   └── threejs/                 # Puente opcional de visualización web 3D en Three.js
└── docs/
    ├── screenshots/             # Capturas del proyecto
    ├── Diagrama_Cableado.png
    ├── Guia_Control_Gestual_WitMotion.pdf
    ├── LEEME_PRIMERO.md
    └── ARREGLOS_WATCHDOG.md
```

---

## 🚀 Guía rápida de puesta en marcha

### 1. Firmware del ESP32
1. Abre `firmware/AMEC_WitMotion/AMEC_WitMotion.ino` en **Arduino IDE**.
2. Instala las bibliotecas:
   - `WebSockets` (Markus Sattler, v2.7.2)
   - `ArduinoJson` (Benoit Blanchon, v7.x)
3. Configura tu red Wi-Fi de **2.4 GHz** en `REDES_WIFI[]` (en local, sin subir tus contraseñas).
4. Selecciona placa **ESP32 Dev Module** y partición **Huge APP (3MB No OTA/1MB SPIFFS)**.
5. Compila y sube el firmware al ESP32.

### 2. Aplicación Android
1. Compila la APK desde `android/`:
   ```bash
   cd android
   ./gradlew :app:assembleDebug
   ./gradlew :app:testDebugUnitTest
   ```
2. Instala `android/app/build/outputs/apk/debug/app-debug.apk` en tu teléfono Android.
3. Conecta tu teléfono a la misma red Wi-Fi 2.4 GHz que el ESP32.
4. En la pestaña **Red**, pulsa **Buscar ESP32** (o escribe su IP), guarda y pulsa **Conectar**.

### 3. Simulación en CoppeliaSim
1. Abre `simulacion/coppeliasim/amec_gemelo.ttt` en **CoppeliaSim Edu** en una PC en la misma red Wi-Fi.
2. Pulsa **Play (▶)**. El ESP32 descubrirá automáticamente la IP de la PC y cambiará de broadcast a unicast.

---

## 📡 Protocolo WebSocket (`ws://<IP_ESP32>:81/`)

| Comando | Ejemplo JSON | Descripción |
| :--- | :--- | :--- |
| Cambiar modo | `{"cmd":"mode","bracelet":false}` | `true` = Brazalete IMU · `false` = Control Manual |
| Movimiento manual | `{"cmd":"move","v":0.18,"w":0.0}` | Solo activo en modo manual (watchdog 500 ms) |
| Paro de emergencia | `{"cmd":"stop"}` | Detiene los motores de inmediato |
| Recalibrar neutro | `{"cmd":"cal"}` | Fija una nueva postura neutra del brazalete (~1 s) |
| Calibración guiada | `{"cmd":"gestos"}` | Inicia el asistente de 3 pasos y guarda ejes en flash |
| Fijar IP CoppeliaSim | `{"cmd":"twin","ip":"192.168.1.50","port":5005}` | Fuerza envío UDP directo a una IP específica |
| Cambiar Wi-Fi ESP32 | `{"cmd":"wifi","ssid":"MiRed24G","pass":"clave"}` | Guarda red 2.4 GHz en NVS y reconecta con respaldo |

También expone `GET http://<IP_ESP32>/api/wifi` para consultar la red actual, señal RSSI y redes conocidas desde la app.

---

## 🔒 Seguridad y credenciales
- El repositorio público **no incluye contraseñas reales de Wi-Fi**.
- `.gitignore` ignora `local.properties`, `wifi_secrets.h`, `secrets.h` y archivos compilados (`*.apk`, `*.bin`, `build/`).
