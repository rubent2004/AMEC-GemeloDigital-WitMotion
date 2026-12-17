# Kit de clase: brazalete WitMotion + ESP32 + CoppeliaSim

Este kit contiene únicamente el recorrido para manejar el AMEC con el brazalete WitMotion BWT901CL: el ESP32 recibe los gestos y controla el robot real; al mismo tiempo envía las velocidades de las ruedas a CoppeliaSim.

## Archivos

- `01_Guia/Guia_Control_Gestual_WitMotion.pdf`: montaje, preparación, carga, calibración y puesta a punto.
- `02_Codigo_ESP32/AMEC_WitMotion/AMEC_WitMotion.ino`: único sketch de Arduino. El decodificador del sensor está integrado en este archivo.
- `02_Codigo_ESP32/AMEC_WitMotion/data/`: la página web del panel (`index.html`, `estilo.css`, `app.js`). **No va dentro del firmware**: se sube por Wi-Fi (ver "Página web").
- `02_Codigo_ESP32/SUBIR_PAGINA.bat` y `subir_pagina.py`: suben la carpeta `data/` al ESP32 sin cable ni recompilar.
- `03_CoppeliaSim/amec_gemelo.ttt`: escena que ya trae el receptor Lua integrado.
- `03_CoppeliaSim/receptor_gemelo.lua`: fuente del receptor. La escena `.ttt` tiene una copia embebida; si se cambia el `.lua`, hay que reemplazar el script de la escena y guardar el `.ttt` desde CoppeliaSim.

## Puesta en marcha resumida

1. En Arduino IDE, instalen las placas ESP32 de Espressif 3.x y las bibliotecas **WebSockets** (Markus Sattler 2.7.2) y **ArduinoJson** (Benoit Blanchon 7.x).
2. Abran `AMEC_WitMotion.ino`. Seleccionen **ESP32 Dev Module**, núcleo ESP32 de Espressif **3.3.x** y la partición **Huge APP (3MB No OTA/1MB SPIFFS)**: el programa ocupa ~1.7 MB y la página se guarda en ese 1 MB extra.
3. Escriban su red Wi-Fi de **2.4 GHz** en la lista `REDES_WIFI` al inicio del código (pueden poner varias; el ESP32 prueba una tras otra). Las redes solo de 5 GHz no funcionan. Carguen el programa.
4. **Suban la página una vez** (ver "Página web"). Mientras no se suba, `http://<IP-del-ESP32>/` lleva a `/admin`.
5. Usen un ESP32 clásico compatible con Bluetooth Classic (ESP32-WROOM/DevKit). Enciendan el brazalete y manténganlo quieto en la postura de reposo al iniciar: el firmware toma esa postura como neutra.
6. Abran `amec_gemelo.ttt` en CoppeliaSim y pulsen Play. Si Windows pregunta por el firewall, permitan CoppeliaSim.
7. La PC y el ESP32 deben estar en la misma red local. **No hace falta escribir la IP de la PC**: el ESP32 envía por broadcast, CoppeliaSim le responde y desde ese momento el envío es directo. En el Monitor Serie (115200) debe aparecer `Gemelo encontrado en <IP de la PC>`.
8. Abran el panel `http://<IP-del-ESP32>/` en el teléfono o la PC (la IP aparece en el Monitor Serie). La primera vez, pulsen **"Configurar gestos"**: el asistente pide (1) mano quieta en reposo, (2) el gesto de avanzar y (3) girar la muñeca a la izquierda. Esos ejes quedan guardados en el ESP32 aunque se apague.
9. Prueben primero sin motores o con las ruedas levantadas:
   - mano hacia adelante/arriba → avanza; hacia abajo → retrocede;
   - apuntar a la izquierda/derecha o girar la muñeca → gira;
   - mano en reposo → se detiene.
   Si el robot se mueve con la mano quieta, pulsen **"Recalibrar neutro"** (o escriban `cal` en el Monitor Serie).
10. Sensibilidad, al inicio del sketch: `IMU_ZONA_MUERTA_DEG` (gesto mínimo), `IMU_LIMITE_DEG` (ángulo de velocidad máxima), `IMU_EXPONENTE`, `IMU_SUAVIZADO_ACELERAR` / `IMU_SUAVIZADO_FRENAR`, `IMU_V_MAX` e `IMU_W_MAX`. `IMU_USAR_APUNTAR` e `IMU_USAR_GIRO_MUNECA` activan cada forma de girar.

## Página web (sin recompilar)

La interfaz vive en la memoria flash del ESP32 (LittleFS), no dentro del firmware. Para cambiarla:

1. Editen los archivos de `02_Codigo_ESP32/AMEC_WitMotion/data/`.
2. Con el ESP32 encendido y la PC en la misma red, hagan doble clic en `SUBIR_PAGINA.bat`. El script **busca solo el ESP32** en la red, junta `estilo.css` y `app.js` dentro de `index.html`, lo comprime (~38 KB → ~11 KB) y lo sube. Si no lo encuentra: `python subir_pagina.py 192.168.1.113` con la IP del Monitor Serie.
3. Recarguen la página en el navegador.

Rescate: `http://<IP-del-ESP32>/admin` siempre está dentro del firmware y permite arrastrar archivos, verlos y borrarlos. Clave de subida: la misma del Wi-Fi `MD` (`CLAVE_SUBIDA` en el sketch; también en `subir_pagina.py`). Si hay varios equipos en la misma red, cambien `NOMBRE_EN_RED` (`amec2`, `amec3`...) en el sketch y en el script.

## Problemas conocidos

- **CoppeliaSim Edu muestra a veces una ventana "Registration"** que congela la simulación: el gemelo deja de moverse hasta cerrarla.
- El brazalete BWT901CL no anuncia su nombre al escanear: si no conecta, copien su MAC del escaneo del Monitor Serie en `IMU_BT_MAC`.
- **RAM muy justa**: Bluetooth Classic y Wi-Fi juntos dejan ~30 KB libres. Por eso la web corre en una tarea aparte, no hay `amec.local` (mDNS) y, si la RAM baja, la página espera unos segundos antes de responder. No agreguen bibliotecas pesadas al sketch.
- Al subir la página, el robot se detiene por seguridad: vuelvan la mano a reposo para reanudar.
- Cada vez que se reinicia el ESP32 se vuelve a tomar el neutro: tengan la mano en reposo cuando conecte el brazalete.

## Nota de CoppeliaSim

La escena `.ttt` trae un receptor embebido. El archivo `.lua` es el código fuente editable; si se cambia, hay que actualizar también el script dentro de la escena. Usen solamente esta escena receptora; no ejecuten además otro puente sobre UDP 5005.

## Precaución de hardware

La conexión del WitMotion a este firmware es Bluetooth Classic; no requiere conectar los pines TTL RX/TX. La compatibilidad Bluetooth SPP requiere un ESP32 clásico; no funciona en ESP32-S2, ESP32-S3 ni ESP32-C3. Para las primeras pruebas mantengan desconectados los motores o levanten las ruedas, y sigan el diagrama y la guía antes de energizar el L298N.

Si se pierde el Wi-Fi o el enlace del brazalete, el firmware detiene los motores. Tras recuperar la conexión, mantengan la muñeca en neutro antes de volver a inclinarla. La velocidad PWM mínima y las constantes del motor deben calibrarse para cada carro.
