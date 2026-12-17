# AMEC Gemelo Digital · Brazalete WitMotion & App Android

Sistema completo de control robótico diferencial con **ESP32**, brazalete IMU **WitMotion BWT901CL**, gemelo digital en **CoppeliaSim** (UDP 20 Hz) y aplicación móvil Android moderna con **Material Design 3 Expressive**.

## Estructura del proyecto

- `android/` — Aplicación Android nativa (Kotlin + Jetpack Compose + Material 3) con:
  - Asistente animado de calibración del brazalete (Neutro y calibración guiada de 3 pasos).
  - Radar gestual en vivo (`Avanzar`, `Girar muñeca`, `Apuntar`) y telemetría IMU (`roll`, `pitch`, `yaw`).
  - Selector de modo **Brazalete (IMU)** ↔ **Control Manual** (Joystick analógico 2D y Cruceta D-Pad con protección watchdog).
  - Pestaña **Gemelo**: lienzo de odometría estimada en vivo, cinemática diferencial (`v`, `w`, `wL`, `wR`) y enlace CoppeliaSim.
  - Pestaña **Red**: autodescubrimiento UDP del ESP32 (`buscar amec`), selector de IP, acceso rápido al Wi-Fi del teléfono y configuración remota del Wi-Fi del ESP32.
- `firmware/AMEC_WitMotion/` — Firmware del ESP32 (`AMEC_WitMotion.ino`) e interfaz web LittleFS (`data/`).
  - Incluye soporte seguro para alternar modo brazalete/manual (`{"cmd":"mode","bracelet":bool}`), movimiento manual (`{"cmd":"move","v":..,"w":..}`), configuración Wi-Fi persistente en NVS (`{"cmd":"wifi","ssid":"..","pass":".."}` y `GET /api/wifi`) y watchdog con resta con signo.
- `simulacion/` — Escena de CoppeliaSim (`coppeliasim/`) y puente de prueba en Three.js (`threejs/`).
- `docs/` — Guías de cableado, calibración y notas técnicas del watchdog.

## Protocolo WebSocket (`ws://<IP_ESP32>:81/`)

| Comando | Ejemplo JSON | Descripción |
| :--- | :--- | :--- |
| Modo | `{"cmd":"mode","bracelet":false}` | Cambia entre brazalete (`true`) y control manual (`false`) |
| Movimiento manual | `{"cmd":"move","v":0.18,"w":0.0}` | Solo activo en modo manual (watchdog 500 ms) |
| Paro de emergencia | `{"cmd":"stop"}` | Detiene motores inmediatamente |
| Calibrar neutro | `{"cmd":"cal"}` | Recalibra postura neutra del brazalete |
| Calibrar gestos | `{"cmd":"gestos"}` | Inicia calibración guiada de 3 pasos |
| Gemelo CoppeliaSim | `{"cmd":"twin","ip":"192.168.1.50","port":5005}` | Fija IP de la PC (opcional, autodescubre por defecto) |
| Cambiar Wi-Fi ESP32 | `{"cmd":"wifi","ssid":"Red24G","pass":"clave"}` | Guarda red 2.4 GHz en NVS y reconecta con respaldo automático |

## Compilar la app Android

```bash
cd android
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```
