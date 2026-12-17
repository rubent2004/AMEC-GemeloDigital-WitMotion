# Arreglos del watchdog — app AMEC Gemelo Digital

Documento de traspaso para continuar en Android Studio. Los cambios de código ya están
aplicados en el working tree; lo que falta es **compilar, correr los tests y verificar en
el robot**, más tres arreglos pendientes que quedaron fuera de este lote.

---

> ## ⚠️ Actualización del 2026-12-12 — leer esto primero
>
> **La causa real del síntoma estaba en el firmware del ESP32, no en la app.** Era un
> desbordamiento de resta sin signo en `revisarWatchdog()` que hacía saltar el watchdog
> en la vuelta siguiente a **cada** `move`, no cada 500 ms. Detalle completo en la
> sección 2.0. **Ya está corregido** en
> `firmware/amec_gemelo/amec_gemelo.ino`; hay que **volver a grabar el ESP32** antes de
> verificar nada de este documento.
>
> **Qué significa para el trabajo en Android Studio:**
>
> - Las causas A, B y C de la sección 2 **no eran** las responsables del síntoma. Los
>   cambios que se hicieron por ellas son correctos y conviene conservarlos como
>   robustez, pero **no hay que atribuirles la solución** ni seguir buscando más causas
>   en el camino de envío de `move`: ese camino ya estaba funcionando a 100 ms.
> - Si al verificar contra el robot el síntoma persiste, lo primero que hay que
>   descartar es que el ESP32 siga con el firmware viejo.
> - El firmware quedó además con **registro de diagnóstico** activado (sección 4.4), que
>   mide la cadencia real de llegada de los `move`. Es la forma de comprobar con datos
>   que el ciclo de 100 ms del app cumple, en vez de deducirlo.

## 1. Contexto del sistema

Cadena completa del proyecto:

```
teléfono (esta app) --WebSocket :81--> ESP32 --UDP :5005, 20 Hz--> PC (CoppeliaSim)
```

El ESP32 (`firmware/amec_gemelo/amec_gemelo.ino`) tiene un **watchdog de "hombre muerto"**:

```cpp
const unsigned long WATCHDOG_MS = 500;    // sin "move" durante 500 ms -> parar

void revisarWatchdog(unsigned long ahora) {
  if (!enMovimiento) {
    return;
  }
  // Resta CON SIGNO, a propósito: ver la sección 2.0.
  long transcurrido = (long)(ahora - ultimoMoveMs);
  if (transcurrido > (long)WATCHDOG_MS) {
    detener();
    paradoPorWatchdog = true;
    Serial.println("Watchdog: 500 ms sin órdenes, robot detenido");
    enviarEstadoATodos();
  }
}
```

(Esta es la versión **ya corregida**. La anterior comparaba
`ahora - ultimoMoveMs > WATCHDOG_MS` en aritmética sin signo y por eso fallaba.)

Por eso **la app tiene que repetir `move` cada 100 ms mientras el botón esté presionado**.
Si pasan 500 ms sin un `move`, el robot para. El campo `wd` de la trama `state` es un
**testigo retenido**: significa "la última parada la hizo el watchdog", y solo se apaga
cuando llega el siguiente `move` o `stop`.

Protocolo, para referencia:

```json
{"cmd":"move","v":0.15,"w":0.0}
{"cmd":"stop"}
{"cmd":"twin","ip":"192.168.1.50","port":5005}
```

```json
{"type":"state","v":0.15,"w":0,"wL":4.545455,"wR":4.545455,"twin":"192.168.1.50:5005","wd":false,"t_ms":123456}
```

---

## 2. El problema que se arregló

**Síntoma observado**: en el Monitor Serie del ESP32 aparece
`Watchdog: 500 ms sin órdenes, robot detenido` **mientras el botón sigue presionado**. El
robot se para solo y la app muestra el cartel del watchdog.

### 2.0 Causa raíz — desbordamiento sin signo en el firmware (ESTA era la del síntoma)

El dato que lo delató: el mensaje salía **muchas veces por segundo** mientras el botón
estaba presionado, no una vez cada 500 ms. Con un watchdog de 500 ms eso es imposible,
porque `detener()` pone `enMovimiento = false` y el disparo no puede repetirse hasta que
llegue otro `move` y lo vuelva a poner en `true`. Es decir: los `move` **sí estaban
llegando**, a ritmo normal, y aun así cada uno disparaba el watchdog.

El motivo está en el orden de `loop()`:

```cpp
void loop() {
  unsigned long ahora = millis();   // (1) t = 1000
  revisarWiFi();
  servidor.handleClient();
  webSocket.loop();                 // (2) llega el move -> ultimoMoveMs = 1002
  revisarWatchdog(ahora);           // (3) compara contra ahora = 1000  <-- VIEJO
```

`ahora` se toma al principio de la vuelta, pero `ultimoMoveMs` se escribe **después**,
dentro de `webSocket.loop()`, al procesar la orden. Basta que la vuelta tarde **1 ms**
para que `ultimoMoveMs` quede por delante de `ahora`. Entonces:

```
ahora - ultimoMoveMs  ==  1000 - 1002  ==  4294967294   (unsigned long, no -2)
4294967294 > 500  ->  el watchdog dispara
```

Resultado: el watchdog saltaba en la vuelta siguiente a **cada `move`**. El robot recibía
la velocidad y se la quitaban microsegundos después, por eso casi no se movía.

**Corrección aplicada** (`firmware/amec_gemelo/amec_gemelo.ino`):

1. `revisarWatchdog()` calcula `long transcurrido = (long)(ahora - ultimoMoveMs);` y
   compara con signo. El caso "la marca es posterior" sale negativo en vez de gigantesco.
   De paso queda cubierta la vuelta de `millis()` a los ~49 días.
2. `loop()` llama `revisarWatchdog(millis())` con marca fresca, para que el tiempo que se
   reporta sea el real.

**Cómo encaja con lo observado:**

| Síntoma | Explicación |
|---|---|
| Líneas y líneas del mismo mensaje | Un disparo por cada `move`, ~10 por segundo |
| Solo mientras se mantiene el botón | `enMovimiento` solo es `true` después de un `move` |
| Al soltar, silencio total | Sin `move`, `enMovimiento` se queda en `false` |
| El robot no avanza | Se le aplica la velocidad y se le retira enseguida |

### 2.1 Causas A, B y C — robustez del app, no la causa del síntoma

Lo que sigue se detectó por lectura de código **antes** de encontrar la causa raíz. Son
huecos reales que podrían abrirse en condiciones de red mala, y los cambios hechos por
ellos se conservan. Pero conviene dejarlo claro para no perder tiempo: **ninguno de los
tres producía el síntoma que se estaba investigando**, y el camino de envío de `move` del
app ya cumplía los 100 ms.

#### Causa A — el filtro de cola podía dejar al robot sin órdenes indefinidamente

En `RobotConnectionRepository.sendMove()` estaba así:

```kotlin
if (ws.queueSize() > 512) return
```

Una trama `move` pesa ~30 bytes, así que 512 bytes son **~17 tramas**. Con el Wi-Fi del
aula congestionado la cola se llena, la app empieza a **descartar `move` en silencio** y
nada fuerza nunca un reenvío: el hueco crece sin tope hasta que la cola drene. Pasados los
500 ms, el watchdog actúa con el dedo todavía apoyado.

#### Causa B — el ciclo de 100 ms corría en el hilo principal y acumulaba atraso

```kotlin
moveLoopJob = viewModelScope.launch {      // Dispatchers.Main.immediate
    while (...) {
        delay(100)
        sendMoveForDirection(direction)
    }
}
```

Dos defectos juntos:

1. `viewModelScope` usa `Dispatchers.Main.immediate`, o sea el **hilo de UI**. Ese hilo
   está ocupado: el ESP32 contesta un `state` por **cada** `move`, así que entran ~10
   tramas por segundo, cada una dispara el `combine` de `uiState` y una recomposición de
   `RobotStatusCard` (9 llamadas a `String.format`). En un teléfono lento el `delay(100)`
   se pasa de largo.
2. El patrón `delay(100); enviar` mide el período **después** de terminar el trabajo, así
   que cada tick lento corre el siguiente y **el atraso se acumula**.

#### Causa C — un `move` rezagado podía ganarle al `stop`

Al soltar el botón, `stopMotionCycleInternal()` hacía `moveLoopJob?.cancel()` y mandaba
`stop`. Pero `cancel()` **no es inmediato**: el ciclo podía estar justo dentro de
`sendMove()` y colar una trama **después** del `stop`. El ESP32 volvía a ponerse en marcha
con el dedo ya levantado, y se quedaba andando hasta que lo paraba el watchdog.

(Este riesgo era chico con el ciclo en el hilo principal, pero al moverlo a otro hilo por
la causa B se volvía real, así que hubo que blindarlo.)

---

## 3. Cambios ya aplicados

### `data/RobotConnectionRepository.kt`

**Plazo máximo para el filtro de cola.** El filtro sigue existiendo (lo pide el prompt del
proyecto: no acumular órdenes viejas), pero ahora **no puede dejar al robot sin un `move`
más de 300 ms**:

```kotlin
companion object {
    const val MAX_QUEUE_BYTES = 512L
    const val MOVE_DEADLINE_MS = 300L   // el ESP32 para a los 500 ms
}

fun sendMove(v: Double, w: Double): Boolean {
    if (!moveAllowed) return false
    if (_connectionState.value !is ConnectionState.Connected) return false
    val ws = webSocket ?: return false

    val now = System.currentTimeMillis()
    val sinceLastMove = now - lastMoveSentAtMs.get()
    if (ws.queueSize() > MAX_QUEUE_BYTES && sinceLastMove < MOVE_DEADLINE_MS) {
        return false
    }
    ...
}
```

**Permiso `moveAllowed` para que el `stop` tenga la última palabra.** Campo `@Volatile`,
lo abre `allowMoves()` (al presionar un botón) y lo cierra `sendStop()`. Mientras está
cerrado, `sendMove()` no envía nada, así que ninguna trama rezagada del ciclo puede volver
a mover el robot después de un `stop`.

`sendMove()` y `sendStop()` ahora **devuelven `Boolean`** (si el socket aceptó la trama).

**`ConnectionState.Error` ahora es alcanzable.** Antes solo se producía dentro de un
`try/catch` alrededor de `Request.Builder().url()`, que no falla nunca; `onFailure` siempre
iba a `Reconnecting`, así que con una IP mal escrita el usuario veía
"Reconectando (intento 47)…" para siempre y **jamás** el mensaje que lo orienta. Ahora se
distingue con el campo `hasBeenOpen`:

- la conexión **nunca llegó a abrirse** → `ConnectionState.Error` con el mensaje
  "No se pudo conectar con `<ip>`:81. Revise la IP, que el teléfono esté en la misma red
  Wi-Fi que el robot y el permiso de red local", y no se reintenta;
- la conexión **se cayó estando abierta** → `Reconnecting` con la espera exponencial
  1/2/4/8/10 s de siempre.

### `ui/viewmodel/ControlViewModel.kt`

**El ciclo de `move` salió del hilo principal y tiene cadencia absoluta:**

```kotlin
companion object {
    const val MOVE_PERIOD_MS = 100L
}

private fun startMoveLoop(direction: Direction) {
    moveLoopJob?.cancel()
    moveLoopJob = viewModelScope.launch(Dispatchers.Default) {
        var nextTickMs = System.currentTimeMillis()
        while (isActive && _activeDirection.value == direction &&
            robotConnectionRepository.connectionState.value is ConnectionState.Connected
        ) {
            sendMoveForDirection(direction)
            nextTickMs += MOVE_PERIOD_MS
            val sleepMs = nextTickMs - System.currentTimeMillis()
            if (sleepMs > 0) delay(sleepMs) else nextTickMs = System.currentTimeMillis()
        }
    }
}
```

El primer `move` ahora sale dentro del ciclo (antes había una llamada suelta antes del
`launch`), y un tick lento no arrastra a los siguientes.

**`onPressDirection` llama a `robotConnectionRepository.allowMoves()`** antes de arrancar
el ciclo.

**`stopMotionCycleInternal()` con el orden correcto**: primero apaga `_activeDirection`
(que es la condición del `while`), después cancela el job, y por último manda `stop`.

**Nuevo `onAppBackgrounded()`**, que corta el ciclo además de mandar `stop`.

**La parada de seguridad por desconexión se mudó del `combine` a un `collect` en `init`.**
Estaba como efecto secundario dentro del `combine` de `uiState`, lo cual es doblemente
malo: `stopMotionCycleInternal()` escribe en `_activeDirection`, que es **una de las
entradas del mismo `combine`** (emisión reentrante), y `uiState` solo se calcula mientras
hay suscriptores (`WhileSubscribed(5000)`), así que la parada de seguridad dependía de que
la UI estuviera visible.

### `MainActivity.kt` y `AMECApplication.kt`

El `ON_STOP` de la Activity hacía esto:

```kotlin
lifecycle.addObserver(object : DefaultLifecycleObserver {
    override fun onStop(owner: LifecycleOwner) {
        appContainer.robotConnectionRepository.sendStop()   // <-- salteaba el ViewModel
    }
})
```

Mandaba el `stop` **pero no cortaba el ciclo**: `moveLoopJob` vive en `viewModelScope`, que
no se cancela en `onStop`. Resultado: salía el `stop` y 100 ms después el ciclo mandaba
otro `move`, o sea **el robot volvía a andar con la pantalla apagada**, hasta que
`ProcessLifecycleOwner` disparaba `disconnect()` unos 700 ms más tarde. Ahora se maneja
dentro de `AMECApp`, donde está el ViewModel:

```kotlin
LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
    controlViewModel.onAppBackgrounded()
}
```

Y el observador de `ProcessLifecycleOwner` **se mudó a `AMECApplication.onCreate()`**: en
`MainActivity.onCreate()` se registraba de nuevo en cada recreación de la Activity (cada
rotación) y nunca se quitaba ninguno.

### `ui/components/RobotStatusCard.kt`

El cartel decía "Detenido por seguridad (watchdog)", en presente, y se mostraba mientras
`wd == true`. Como `wd` es un testigo retenido en el ESP32 que solo se apaga con el
siguiente `move`/`stop`, el cartel quedaba pegado mucho después del evento y se leía como
una falla actual. Ahora dice **"La última parada la hizo el watchdog (faltaron órdenes)"**.

### `app/src/test/.../RobotConnectionRepositoryTest.kt`

- `testPeriodicMoveMessagesAndStopOnRelease` ahora llama a `repository.allowMoves()` antes
  de los `sendMove` (sin eso el repositorio los bloquea y el test queda en rojo).
- Test nuevo `testStopBlocksLateMoveFrames`, que fija la invariante de la causa C: después
  de un `stop`, un `move` posterior no se envía.

---

## 4. Lo que hay que hacer en Android Studio

### 4.1 Compilar y correr los tests

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

Si algún import quedó sin resolver, los que se agregaron son:

- `ControlViewModel.kt`: `kotlinx.coroutines.Dispatchers`
- `MainActivity.kt`: `androidx.lifecycle.Lifecycle`,
  `androidx.lifecycle.compose.LifecycleEventEffect` (se quitaron
  `DefaultLifecycleObserver`, `LifecycleOwner`, `ProcessLifecycleOwner`)
- `AMECApplication.kt`: `androidx.lifecycle.DefaultLifecycleObserver`,
  `androidx.lifecycle.LifecycleOwner`, `androidx.lifecycle.ProcessLifecycleOwner`
- `RobotConnectionRepositoryTest.kt`: `org.junit.Assert.assertFalse`

`LifecycleEventEffect` viene de `androidx.lifecycle:lifecycle-runtime-compose`, que ya está
en las dependencias (`libs.androidx.lifecycle.runtime.compose`).

### 4.2 Verificar contra el robot

> **Requisito previo:** el ESP32 tiene que estar grabado con el firmware corregido
> (sección 2.0). Con el firmware viejo **todas** estas pruebas fallan, hagan lo que hagan
> los cambios del app. Para confirmar que es el nuevo, al arrancar imprime una cabecera
> `amec_gemelo - MODO DIAGNOSTICO | arranque: ...`.

Con el ESP32 encendido y el Monitor Serie abierto a **115200**:

1. **Mantener Avanzar 30 segundos seguidos.** No debe aparecer ni un `*** WATCHDOG`, y la
   columna `+N ms` de las líneas `move` debe quedarse alrededor de **100 ms**. Si se ven
   valores de 300, 600 o más, ahí sí habría un problema de cadencia en el app y las
   causas A/B/C vuelven a ser relevantes.
2. **Soltar el botón.** Tiene que aparecer el `stop` y el robot parar en el momento, sin
   ningún `move` posterior.
3. **Mantener Avanzar y apretar el botón de encendido** (pantalla apagada). El robot debe
   parar y **no volver a arrancar**. Antes volvía a andar ~700 ms.
4. **Poner una IP equivocada y pulsar Conectar.** Debe aparecer el mensaje
   "No se pudo conectar con …" y no un "Reconectando (intento N)…" infinito.
5. **Apagar el ESP32 con el botón presionado.** El watchdog **sí** debe actuar: es su
   trabajo. El cartel de la app debe decir "La última parada la hizo el watchdog".

### 4.3 Arreglos pendientes (no entran en este lote)

**a) La cruceta está dentro de un `verticalScroll` — prioridad alta.**
`ControlScreen.kt` envuelve toda la columna en `.verticalScroll(rememberScrollState())`, y
`MotionDPad` usa `awaitEachGesture { awaitFirstDown(); ...; waitForUpOrCancellation() }`.
En cuanto el dedo se desplaza más que el *touch slop*, el contenedor de scroll **consume
el gesto**, `waitForUpOrCancellation()` devuelve `null` y se llama a `onRelease()`: el
robot se detiene con el dedo todavía apoyado. Opciones: sacar la cruceta de la columna con
scroll, o consumir el gesto en el `pointerInput` del botón para que el scroll no se lo
quede.

**b) Escritura a DataStore por cada píxel del deslizador.**
`ControlViewModel.onVChanged`/`onWChanged` lanzan un `saveSpeeds` por cada callback del
`Slider`, o sea decenas de escrituras encoladas por arrastre. Guardar en
`onValueChangeFinished`, o con un debounce.

**c) `RobotConnectionRepositoryTest` falla en el `tearDown`.**
`testTwinMessageSentFirstOnConnection` falla con
`java.io.IOException: Gave up waiting for queue to shut down` en
`server.shutdown()` — es infraestructura de test, no un bug de la app: el repositorio
reintenta la conexión para siempre y MockWebServer no logra cerrar. Guardar el
`RobotConnectionRepository` en un campo y desconectarlo en el `@After`, antes de
`server.shutdown()`; y de paso darle al repositorio una forma de cancelar su
`repositoryScope` (hoy no se libera nunca).

**d) Detalle menor**: `ProtocolMessages.kt` importa `java.util.Locale` sin usarlo.

### 4.4 Registro de diagnóstico del firmware — cómo leerlo

El firmware quedó con instrumentación temporal activa. Sirve para medir, desde el lado
del robot, si el app cumple la cadencia — en vez de suponerlo. Se apaga poniendo
`#define DIAG 0` en el `.ino`; con `#define DIAG_CADA_MOVE 0` se queda solo el resumen.

**Una línea por cada `move` recibido:**

```
move #142  +101 ms  v=0.150 w=0.000  ->  wL=4.55 wR=4.55  cli=0
```

`+N ms` es el hueco real desde el `move` anterior, medido **en el robot**. Es la cifra que
importa: mide llegada, no envío. Si pasa de 500 ms la línea termina en
`<-- HUECO > 500 ms`.

**Un resumen por segundo:**

```
RESUMEN t=42s | move 10/s (hueco min 98 med 101 max 104 ms) | tramas 10 err 0 | wd 0
 | con 1 desc 0 pong 0 | loop 8421 vueltas, peor 3100 us
 (wifi 12 http 980 ws 3050 wd 40 udp 210) | cli 1 | RSSI -58 | heap 182340
```

Qué mirar, en orden:

- `move N/s` — debe ser ~10 con el botón presionado. Si es 0, no está llegando nada.
- `hueco max` — el peor hueco del segundo. Debe quedar bien por debajo de 500.
- `desc` — desconexiones. Si sube, el socket se cae y reabre, y ese corte es lo que mata
  al watchdog, no la cadencia.
- `err` — tramas rechazadas (JSON inválido, `cmd` desconocido). Debe quedarse en 0.
- `peor ... us` — duración de la peor vuelta de `loop()`, desglosada por parte (`wifi`,
  `http`, `ws`, `wd`, `udp`). Si alguna se va a cientos de miles de µs, el ESP32 se
  bloqueó ahí y el retraso es suyo, no del teléfono. Nota: con `DIAG_CADA_MOVE 1` el
  tiempo de imprimir las líneas se contabiliza dentro de `ws`, así que ese número sale
  inflado; para medir el loop de verdad, poner `DIAG_CADA_MOVE 0`.

**Otros mensajes útiles:**

- `*** CONEXION #n` / `*** DESCONEXION #n` con marca de tiempo.
- `JSON INVALIDO (...) trama cruda: ...` — imprime el texto que llegó, tal cual.
- `*** WATCHDOG #n: N ms sin "move" | llegaron N desde el disparo anterior | ...`
- Al arrancar, el motivo del último arranque. Si alguna vez dice
  `BROWNOUT (CAIDA DE TENSION)`, el problema es la alimentación al arrancar los motores,
  no el software.

---

## 5. Invariantes que no hay que romper

Cualquier cambio futuro en el camino de los `move` tiene que seguir cumpliendo esto:

1. **Mientras un botón esté presionado y haya conexión, nunca pasan más de ~300 ms sin que
   salga un `move`.** El ESP32 para a los 500 ms.
2. **Un `stop` no puede ser seguido por un `move` que no venga de una pulsación nueva.**
   Es lo que garantiza el permiso `moveAllowed`.
3. **`stop` nunca se omite** por cola llena ni por ningún filtro.
4. **El ciclo de `move` no corre en el hilo principal**, porque compite con las ~10
   recomposiciones por segundo que generan las tramas `state`.
5. **El watchdog del ESP32 no es un bug**: si la red se cae o la app se va a segundo plano,
   que el robot se pare es exactamente lo que tiene que pasar. El objetivo es que no salte
   por culpa de la app cuando el usuario está manejando.
6. **Antes de culpar al app, comprobar la cadencia medida en el robot.** La columna
   `+N ms` del registro de diagnóstico (sección 4.4) dice si los `move` llegan cada
   ~100 ms. Si llegan bien y el watchdog igual salta, el fallo está en el firmware, como
   pasó con el caso de la sección 2.0.
7. **Al comparar tiempos de `millis()`, restar con signo.** `(long)(a - b)` y no
   `a - b` a secas: en `unsigned long` una marca posterior produce un número cercano a
   2^32 en vez de un negativo. Vale para el firmware y para cualquier cálculo equivalente
   con `System.currentTimeMillis()` en el app.
